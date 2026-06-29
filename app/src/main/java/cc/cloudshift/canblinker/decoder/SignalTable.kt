package cc.cloudshift.canblinker.decoder

/**
 * THE decode table. To add a signal you discovered in a sniffer session, add one
 * line here — nothing else in the app changes. The overlay and any future widget
 * just read CanRepository.signal("<name>").
 *
 * !!! UNVERIFIED !!!
 * The IDs/bytes below come from KTM 790/890 community CAN research and are a
 * STARTING POINT. Confirm each against your own captures (Phase 1) before
 * trusting it. KTM byte order and scaling vary across model years and ECUs.
 *
 * Signal naming convention: lower_snake_case. The overlay looks for
 * "blinker_left" / "blinker_right" (non-zero = on) — discover that frame first.
 */
object SignalTable {

    // Common signal-name constants (avoid typos in consumers like the overlay).
    const val THROTTLE = "throttle"
    const val GEAR = "gear"
    const val FRONT_BRAKE = "front_brake"
    const val REAR_BRAKE = "rear_brake"
    const val RIDING_MODE = "riding_mode"
    const val ABS_STATE = "abs_state"
    const val BLINKER_LEFT = "blinker_left"
    const val BLINKER_RIGHT = "blinker_right"

    val SPECS: List<SignalSpec> = listOf(

        // 0x120 byte 3 — throttle position (raw 0..255; scale once verified)
        SignalSpec(THROTTLE, 0x120) { it.u8(3) },

        // 0x129 byte 1 — gear / clutch position (raw enum; map to gear once verified)
        SignalSpec(GEAR, 0x129) { it.u8(1) },

        // 0x290 bytes 1-2 — front brake pressure (endianness UNVERIFIED; try both)
        SignalSpec(FRONT_BRAKE, 0x290) { it.u16be(1) },

        // 0x12B bytes 3-4 — rear brake pressure
        SignalSpec(REAR_BRAKE, 0x12B) { it.u16be(3) },

        // 0x450 bits 36-37 — riding mode (2-bit field); bit 33 — ABS state
        SignalSpec(RIDING_MODE, 0x450) { it.bits2(36) },
        SignalSpec(ABS_STATE, 0x450) { it.bit(33) },

        // ----------------------------------------------------------------------
        // BLINKERS — frame ID UNKNOWN. Discover it in a sniffer session, then add:
        //
        //   SignalSpec(BLINKER_LEFT,  0x???) { it.bit(?) },
        //   SignalSpec(BLINKER_RIGHT, 0x???) { it.bit(?) },
        //
        // Capture method: toggle ONLY the left blinker, save session, diff the log
        // for a byte/bit that flips with the flash cadence. Repeat for right.
        // ----------------------------------------------------------------------
    )

    /** frameId -> specs that consume it. Built once; used by FrameDecoder. */
    val BY_FRAME_ID: Map<Int, List<SignalSpec>> = SPECS.groupBy { it.frameId }
}
