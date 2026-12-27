package dev.antigravity.fluidtransit.data.store

/** Un doppio tocco o una rimozione gia' sincronizzata non sono errori del disco. */
enum class SaveResult { SAVED, UNCHANGED, READ_FAILED, WRITE_FAILED }

internal inline fun afterWrite(written: Boolean, notify: () -> Unit): SaveResult {
    if (!written) return SaveResult.WRITE_FAILED
    notify()
    return SaveResult.SAVED
}
