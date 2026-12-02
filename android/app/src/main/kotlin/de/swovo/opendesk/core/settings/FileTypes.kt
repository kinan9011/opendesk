package de.swovo.opendesk.core.settings

/**
 * The file types a chat widget may take (`internal/helpdesk/hd/filetypes.go` `fileTypes` 21-48, `CleanFileTypes` 131: an unknown id is `422`, the list is kept in catalog order, an empty list takes any
 * file but a program or a script). The table is this app's copy; `FileTypesTest.theCatalogIsTheServersIdsInTheServersOrder` reads the Go file and fails when the two differ or the file is missing.
 */
object FileTypes {
    data class Type(val id: String, val group: String)

    val all: List<Type> = listOf(
        Type("png", "Images"), Type("jpg", "Images"), Type("gif", "Images"), Type("webp", "Images"), Type("heic", "Images"),
        Type("pdf", "Documents"), Type("txt", "Documents"), Type("csv", "Documents"), Type("rtf", "Documents"), Type("doc", "Documents"), Type("docx", "Documents"), Type("odt", "Documents"),
        Type("xls", "Spreadsheets"), Type("xlsx", "Spreadsheets"), Type("ods", "Spreadsheets"),
        Type("ppt", "Presentations"), Type("pptx", "Presentations"), Type("odp", "Presentations"),
        Type("mp4", "Media"), Type("mov", "Media"), Type("mp3", "Media"), Type("m4a", "Media"), Type("wav", "Media"), Type("webm", "Media"), Type("ogg", "Media"),
        Type("zip", "Archives"),
    )
    val ids: List<String> = all.map { it.id }

    /** The name shown for an id: the group and the extension, such as "Images: PNG". */
    fun title(id: String): String = all.firstOrNull { it.id == id }?.let { "${it.group}: ${id.uppercase()}" } ?: id.uppercase()

    /** What an empty choice means, in words. */
    const val ANY = "No type chosen: visitors may send any file except a program or a script."
}
