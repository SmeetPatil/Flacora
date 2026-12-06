//! Flacora's dashed file drop target and browse button.

use super::{Spinner, icons, theme::{FLACORA, FOCUS_RING_OFFSET, FOCUS_RING_WIDTH, Kit}};
use rune::{Cursor, El, col, el, icon, text};

pub fn file_drop_target(k: &Kit, title: impl Into<String>, hint: &str, active: bool, busy: bool) -> El {
    let accent = if active { k.c.border_focus } else { k.c.text_strong };
    let symbol = if busy {
        Spinner::new().size(FLACORA.spinner.large).build(k)
    } else {
        icon(&icons::FILE_UP, FLACORA.artwork.drop_glyph).color(accent)
    };
    let mut message = col().center().gap(FLACORA.spacing.label).child(
        text(title.into()).role(if busy { "status" } else { "heading" }).font(k.subheading).color(accent),
    );
    if !busy {
        message = message.child(text(hint.to_owned()).font(k.ty.body).color(k.drop_hint));
    }

    col().w_full().max_w(FLACORA.overlay.file_drop_width).h(FLACORA.overlay.file_drop_height)
        .center().gap(FLACORA.spacing.section)
        .child(el().size(FLACORA.artwork.drop_frame, FLACORA.artwork.drop_frame).center()
            .radius(FLACORA.artwork.round_radius).fill(if active { k.c.layer_04 } else { k.c.layer_02 })
            .child(symbol).a11y_hidden())
        .child(message)
        .role("button").focusable(true)
        .focus_ring(FOCUS_RING_WIDTH, FOCUS_RING_OFFSET, k.c.border_focus)
        .cursor(Cursor::Pointer)
        .radius(k.radius.md)
        .fill(if active { k.colors.drop_target_active } else { k.c.bg_base })
        .hover(k.c.hover)
        .border(if active { FLACORA.border.emphasis } else { FLACORA.border.normal }, if active { k.c.border_focus } else { k.c.border_strong })
        .border_dash(FLACORA.overlay.file_drop_dash_length, FLACORA.overlay.dash_gap)
}
