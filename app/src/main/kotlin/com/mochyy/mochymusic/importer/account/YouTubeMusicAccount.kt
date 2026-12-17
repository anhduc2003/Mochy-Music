// YouTubeMusicAccount.kt

package com.mochyy.mochymusic.importer.account

import com.mochyy.mochymusic.importer.ImportedTrack
import com.mochyy.mochymusic.importer.toImportedTrack
import com.mochyy.mochymusic.backend.CatalogBackend
import com.mochyy.mochymusic.module.catalog.PlaylistItem
import com.mochyy.mochymusic.backend.completed

private const val LIKED_ID = "LM"

/** Uses the app's own YouTube sign-in; songs keep their exact ids, so nothing is searched. */
class YouTubeMusicLibrary(
    override val accountName: String?,
    override val accountPhotoUrl: String? = null,
) : AccountLibrary {

    override suspend fun playlists(): List<RemotePlaylist> {
        val page = CatalogBackend.library("FEmusic_liked_playlists").completed().getOrElse {
            throw AccountImportException("Không thể đọc danh sách phát YouTube Music. Hãy kiểm tra xem bạn đã đăng nhập chưa.")
        }
        val result = mutableListOf(RemotePlaylist(LIKED_ID, "Liked music", null, isLiked = true))
        page.items.filterIsInstance<PlaylistItem>()
            // LM is listed above; SE is the "Episodes for later" podcast list
            .filterNot { it.id == LIKED_ID || it.id == "SE" }
            .forEach { playlist ->
                result += RemotePlaylist(
                    id = playlist.id,
                    name = playlist.title,
                    trackCount = playlist.songCountText?.let { Regex("""\d[\d,.]*""").find(it)?.value?.filter(Char::isDigit)?.toIntOrNull() },
                    subtitle = playlist.author?.name,
                    coverUrl = playlist.thumbnail,
                )
            }
        return result
    }

    override suspend fun tracks(playlist: RemotePlaylist): List<ImportedTrack> {
        val page = CatalogBackend.playlist(playlist.id).completed().getOrElse {
            throw AccountImportException("Không thể đọc danh sách phát YouTube Music. Hãy kiểm tra xem bạn đã đăng nhập chưa.")
        }
        return page.songs.map { it.toImportedTrack() }
    }
}
