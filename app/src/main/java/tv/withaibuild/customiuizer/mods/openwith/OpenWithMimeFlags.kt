package tv.withaibuild.customiuizer.mods.openwith

/** Persisted bits follow the settings MIME choices in display order. */
internal object OpenWithMimeFlags {
    const val IMAGE = 1
    const val AUDIO = 2
    const val VIDEO = 4
    const val DOCUMENT = 8
    const val ARCHIVE = 16
    const val LINK = 32
    const val OTHERS = 64
    const val ALL = IMAGE or AUDIO or VIDEO or DOCUMENT or ARCHIVE or LINK or OTHERS
}
