package cc.cloudshift.canblinker.decoder

import cc.cloudshift.canblinker.core.CanFrame
import cc.cloudshift.canblinker.core.CanRepository

/**
 * Applies [SignalTable] to incoming frames and writes results into
 * CanRepository.signals. Stateless and cheap: a hash lookup per frame, only
 * touching the table when a frame ID is one we care about.
 */
object FrameDecoder {

    fun decode(frame: CanFrame) {
        val specs = SignalTable.BY_FRAME_ID[frame.id] ?: return
        for (spec in specs) {
            val value = spec.decode(frame.data) ?: continue
            CanRepository.signals[spec.name] = value
        }
    }
}
