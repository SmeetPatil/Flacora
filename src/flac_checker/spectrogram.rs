//! Overlapping Hann windows for display, independent of the sampled cutoff check.

use super::{WINDOW, WindowFft};
use rustfft::{Fft, num_complex::Complex32};
use std::sync::{Arc, OnceLock};

pub const SPECTROGRAM_BANDS: usize = 512;
pub const SPECTROGRAM_FLOOR_DB: f32 = -120.0;
const BINS_PER_BAND: usize = WINDOW / 2 / SPECTROGRAM_BANDS;
const MAX_COLUMNS: usize = 1536;
type Column = [u8; SPECTROGRAM_BANDS];

#[derive(Debug)]
pub struct Spectrogram {
    pub duration_seconds: f64,
    pub columns: Vec<Column>,
    pub(crate) pixels: OnceLock<rune::Pixels>,
}

impl Spectrogram {
    pub fn new(duration_seconds: f64, columns: Vec<Column>) -> Self {
        Self { duration_seconds, columns, pixels: OnceLock::new() }
    }
}

pub(super) struct Capture {
    transform: WindowFft,
    samples: Vec<Vec<f32>>,
    rate: u32,
    hop: usize,
    expected_windows: Option<u64>,
    columns: Vec<Column>,
    windows: u64,
    windows_per_column: u64,
}

impl Capture {
    pub fn new(rate: u32, channels: usize, expected_frames: u64, fft: Arc<dyn Fft<f32>>) -> Self {
        let hop = (rate as usize / 80).clamp(WINDOW / 4, WINDOW / 2);
        let expected_windows = (expected_frames > 0).then(|| expected_frames.saturating_sub(WINDOW as u64).div_ceil(hop as u64) + 1);
        Self {
            transform: WindowFft::new(fft),
            samples: (0..channels).map(|_| Vec::with_capacity(WINDOW)).collect(),
            rate,
            hop,
            expected_windows,
            columns: Vec::with_capacity(expected_windows.map_or(0, |count| count.min(MAX_COLUMNS as u64) as usize)),
            windows: 0,
            windows_per_column: 1,
        }
    }

    pub fn add(&mut self, audio: &[Vec<i32>], frames: usize, scale: f32) {
        let mut offset = 0;
        while offset < frames {
            let count = (WINDOW - self.samples[0].len()).min(frames - offset);
            for (samples, plane) in self.samples.iter_mut().zip(audio) {
                samples.extend(plane[offset..offset + count].iter().map(|&sample| sample as f32 * scale));
            }
            offset += count;
            if self.samples[0].len() == WINDOW {
                self.push_window();
                for samples in &mut self.samples {
                    samples.copy_within(self.hop.., 0);
                    samples.truncate(WINDOW - self.hop);
                }
            }
        }
    }

    fn push_window(&mut self) {
        let count = self.samples[0].len();
        // A full-scale sine has a magnitude of half the Hann window's coherent gain.
        let gain = if count == 1 { 1.0 } else { count as f32 / 4.0 };
        let mut band_power = [0.0f32; SPECTROGRAM_BANDS];
        for samples in &self.samples {
            if samples.iter().all(|&sample| sample == 0.0) {
                continue;
            }
            let (bands, _) = self.transform.transform(samples).as_chunks::<BINS_PER_BAND>();
            for (power, bins) in band_power.iter_mut().zip(bands) {
                let peak = bins.iter().map(Complex32::norm_sqr).fold(0.0, f32::max);
                *power = power.max(peak);
            }
        }
        let column = band_power.map(|power| {
            let db = 10.0 * (power / (gain * gain)).log10();
            (255.0 * (1.0 - db / SPECTROGRAM_FLOOR_DB).clamp(0.0, 1.0)).round() as u8
        });
        self.push_column(column);
    }

    fn push_column(&mut self, column: Column) {
        let index = if let Some(expected) = self.expected_windows {
            // Spread the windows uniformly across the raster when STREAMINFO gives the length.
            let width = expected.min(MAX_COLUMNS as u64);
            (self.windows.min(expected - 1) * width / expected) as usize
        } else {
            if self.windows / self.windows_per_column == MAX_COLUMNS as u64 {
                // Streams without a known length keep the entire timeline at bounded memory.
                for index in 0..MAX_COLUMNS / 2 {
                    let [left, right] = [self.columns[index * 2], self.columns[index * 2 + 1]];
                    self.columns[index] = std::array::from_fn(|band| left[band].max(right[band]));
                }
                self.columns.truncate(MAX_COLUMNS / 2);
                self.windows_per_column *= 2;
            }
            (self.windows / self.windows_per_column) as usize
        };
        if let Some(current) = self.columns.get_mut(index) {
            for (level, peak) in current.iter_mut().zip(column) {
                *level = (*level).max(peak);
            }
        } else {
            self.columns.push(column);
        }
        self.windows += 1;
    }

    pub fn finish(mut self, frames: u64) -> Spectrogram {
        let buffered = self.samples[0].len();
        if buffered > 0 && (self.windows == 0 || buffered > WINDOW - self.hop) {
            self.push_window();
        }
        Spectrogram::new(frames as f64 / f64::from(self.rate), self.columns)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use rustfft::FftPlanner;

    fn tone(bin: usize, frames: usize) -> Vec<i32> {
        (0..frames).map(|index| {
            (10_000.0 * (std::f32::consts::TAU * (index * bin) as f32 / WINDOW as f32).sin()).round() as i32
        }).collect()
    }

    #[test]
    fn the_spectrogram_places_a_tone_in_its_frequency_band() {
        let fft = FftPlanner::new().plan_fft_forward(WINDOW);
        let mut analysis = Capture::new(48_000, 1, WINDOW as u64, fft);
        let bin = 120;
        analysis.add(&[tone(bin, WINDOW)], WINDOW, 1.0 / 32768.0);
        let spectrum = analysis.finish(WINDOW as u64);
        assert_eq!(spectrum.columns.len(), 1);
        let column = spectrum.columns[0];
        let (peak, level) = column.iter().copied().enumerate().max_by_key(|(_, level)| *level).unwrap();
        assert_eq!(peak, bin / BINS_PER_BAND);
        assert!(level > 200);
        assert!(column[SPECTROGRAM_BANDS - 1] < 60);
    }

    #[test]
    fn overlapping_windows_capture_short_bursts_between_sparse_samples() {
        let fft = FftPlanner::new().plan_fft_forward(WINDOW);
        let frames = 12_000;
        let mut analysis = Capture::new(48_000, 1, frames as u64, fft);
        let mut audio = vec![0; frames];
        audio[6_000..7_024].copy_from_slice(&tone(120, 1024));
        analysis.add(&[audio], frames, 1.0 / 32768.0);
        let spectrum = analysis.finish(frames as u64);
        assert_eq!(spectrum.columns.len(), 9);
        assert_eq!(spectrum.columns[0], [0; SPECTROGRAM_BANDS]);
        assert!(spectrum.columns[4][120 / BINS_PER_BAND] > 150);
        assert_eq!(spectrum.columns[8], [0; SPECTROGRAM_BANDS]);
    }
}
