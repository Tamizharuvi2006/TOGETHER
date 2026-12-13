package com.together.music.playback
/** Upstream decoder diagnostics can contain URLs; keep them out of application logs. */
internal object SafeExtractorLog {
    fun d(tag: String, message: String) = Unit
    fun i(tag: String, message: String) = Unit
    fun w(tag: String, message: String) = Unit
    fun e(tag: String, message: String) = Unit
}
