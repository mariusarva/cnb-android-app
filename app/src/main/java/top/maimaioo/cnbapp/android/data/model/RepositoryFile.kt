package top.maimaioo.cnbapp.android.data.model

/** 文件预览不再把图片等二进制内容解码成 UTF-8。 */
sealed interface RepositoryFile {
    data class Text(val content: String) : RepositoryFile
    class Image(val bytes: ByteArray) : RepositoryFile
    data class Binary(val size: Int) : RepositoryFile
}
