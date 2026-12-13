package id.faygo.faydrive

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/** Satu file di dalam folder (channel / Saved Messages). */
data class DriveFile(
    val messageId: Long,
    val chatId: Long,
    val name: String,
    val mime: String,
    val size: Long,
    val date: Int,
    val fileId: Int,
    val kind: Kind,
    val localPath: String?,
    val caption: String,
    val thumbFileId: Int = 0,
    val thumbLocalPath: String? = null,
    val isPinned: Boolean = false
) {
    enum class Kind { PHOTO, VIDEO, AUDIO, DOCUMENT, ARCHIVE }
}

data class DriveFolder(val chatId: Long, val title: String, val isSaved: Boolean, val memberCount: Int, val isGroup: Boolean = false, val isBot: Boolean = false, val typeLabel: String = "", val isCloud: Boolean = false)

/**
 * Mesin Telegram (TDLib resmi). Semua komunikasi langsung HP -> server Telegram,
 * tidak ada server FayDrive di tengah. Kredensial dimasukkan pengguna di aplikasi.
 */
object TdEngine {
    private val main = Handler(Looper.getMainLooper())
    private var client: Client? = null
    private var appCtx: Context? = null

    var authState: TdApi.AuthorizationState? = null
        private set
    var connectionText: String = "Menghubungkan…"
        private set
    var me: TdApi.User? = null
        private set

    val chats = ConcurrentHashMap<Long, TdApi.Chat>()
    val users = ConcurrentHashMap<Long, TdApi.User>()

    var onAuthState: ((TdApi.AuthorizationState) -> Unit)? = null
    var onConnection: ((String) -> Unit)? = null
    var onFileUpdate: ((TdApi.File) -> Unit)? = null
    var onSendSucceeded: ((TdApi.Message) -> Unit)? = null
    var onSendFailed: ((TdApi.Message, String) -> Unit)? = null
    var onNewMessage: ((TdApi.Message) -> Unit)? = null
    var onDeleteMessages: ((Long, LongArray) -> Unit)? = null
    var onMessageContent: ((Long, Long) -> Unit)? = null

    @Volatile private var started = false
    @Volatile var parametersSet = false
        private set

    fun start(ctx: Context) {
        appCtx = ctx.applicationContext
        if (started) {
            // Aplikasi dibuka lagi setelah ditinggal (mis. cari api_hash):
            // minta status otorisasi lagi supaya layar tidak kosong/ngehang.
            send(TdApi.GetAuthorizationState(), { state ->
                authState = state
                main.post { onAuthState?.invoke(state) }
            }, { })
            return
        }
        started = true
        try { System.loadLibrary("tdjni") } catch (e: Throwable) { /* sudah dimuat */ }
        Client.execute(TdApi.SetLogVerbosityLevel(1))
        client = Client.create({ update -> handleUpdate(update) }, null, null)
        // Memicu status otorisasi awal.
        send(TdApi.GetAuthorizationState(), { /* update menyusul */ }, { })
    }

    private fun handleUpdate(update: TdApi.Object) {
        when (update) {
            is TdApi.UpdateAuthorizationState -> {
                authState = update.authorizationState
                if (update.authorizationState is TdApi.AuthorizationStateReady) refreshMe()
                main.post { onAuthState?.invoke(update.authorizationState) }
            }
            is TdApi.UpdateConnectionState -> {
                connectionText = when (update.state) {
                    is TdApi.ConnectionStateReady -> "Terhubung"
                    is TdApi.ConnectionStateConnecting -> "Menghubungkan…"
                    is TdApi.ConnectionStateConnectingToProxy -> "Menghubungkan ke proxy…"
                    is TdApi.ConnectionStateUpdating -> "Memperbarui…"
                    is TdApi.ConnectionStateWaitingForNetwork -> "Menunggu jaringan"
                    else -> "Menghubungkan…"
                }
                main.post { onConnection?.invoke(connectionText) }
            }
            is TdApi.UpdateNewChat -> chats[update.chat.id] = update.chat
            is TdApi.UpdateUser -> users[update.user.id] = update.user
            is TdApi.UpdateChatTitle -> chats[update.chatId]?.title = update.title
            is TdApi.UpdateFile -> main.post { onFileUpdate?.invoke(update.file) }
            is TdApi.UpdateMessageSendSucceeded -> main.post { onSendSucceeded?.invoke(update.message) }
            is TdApi.UpdateMessageSendFailed ->
                main.post { onSendFailed?.invoke(update.message, update.error.message ?: "Gagal mengirim") }
            is TdApi.UpdateNewMessage -> main.post { onNewMessage?.invoke(update.message) }
            is TdApi.UpdateDeleteMessages ->
                main.post { onDeleteMessages?.invoke(update.chatId, update.messageIds) }
            is TdApi.UpdateMessageContent ->
                main.post { onMessageContent?.invoke(update.chatId, update.messageId) }
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : TdApi.Object> send(
        function: TdApi.Function<T>,
        onOk: (T) -> Unit,
        onError: (String) -> Unit = {}
    ) {
        val c = client
        if (c == null) { main.post { onError("Mesin Telegram belum siap") }; return }
        c.send(function, { result ->
            if (result is TdApi.Error) {
                val msg = friendlyError(result)
                main.post { onError(msg) }
            } else {
                @Suppress("UNCHECKED_CAST")
                main.post { onOk(result as T) }
            }
        }, { e -> main.post { onError(e.message ?: "Kesalahan tak dikenal") } })
    }

    private fun friendlyError(e: TdApi.Error): String {
        val m = e.message ?: "Kesalahan ${e.code}"
        return when {
            m.contains("PHONE_NUMBER_INVALID") -> "Nomor HP tidak valid. Pakai format +62…"
            m.contains("PHONE_CODE_INVALID") -> "Kode verifikasi salah."
            m.contains("PHONE_CODE_EXPIRED") -> "Kode sudah kedaluwarsa, minta kode baru."
            m.contains("PASSWORD_HASH_INVALID") -> "Password verifikasi dua langkah salah."
            m.contains("FLOOD_WAIT") -> "Terlalu sering mencoba. Tunggu sebentar lalu coba lagi."
            m.contains("API_ID_INVALID") || m.contains("API_HASH_INVALID") ->
                "api_id / api_hash tidak cocok ($m). Cek lagi di my.telegram.org — pastikan api_id dan api_hash dari aplikasi yang sama, api_hash 32 karakter."
            else -> m
        }
    }

    /** Pasang parameter TDLib dengan api_id/api_hash milik pengguna sendiri. */
    fun setParameters(ctx: Context, apiId: Int, apiHash: String, onError: (String) -> Unit) {
        // TDLib menolak setTdlibParameters kedua ("Unexpected setTdlibParameters").
        if (parametersSet) return
        parametersSet = true
        val dbDir = File(ctx.filesDir, "tdlib").apply { mkdirs() }
        val filesDir = File(ctx.filesDir, "tdfiles").apply { mkdirs() }
        // Kunci enkripsi database lokal: dibuat acak sekali, disimpan terenkripsi.
        var keyB64 = Vault.get(ctx, "db_key")
        if (keyB64 == null) {
            val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
            keyB64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            Vault.put(ctx, "db_key", keyB64)
        }
        val key = Base64.decode(keyB64, Base64.NO_WRAP)
        val params = TdApi.SetTdlibParameters(
            false,
            dbDir.absolutePath,
            filesDir.absolutePath,
            key,
            true, true, true, false,
            apiId, apiHash,
            "id",
            Build.MODEL ?: "Android",
            "Android ${Build.VERSION.RELEASE}",
            "1.0.0"
        )
        send(params, { /* status otorisasi berikutnya datang lewat update */ }, { err ->
            parametersSet = false
            onError(err)
        })
    }

    fun refreshMe() {
        send(TdApi.GetMe(), { user -> me = user }, { })
    }

    fun logout(onDone: () -> Unit) {
        send(TdApi.LogOut(), { me = null; onDone() }, { onDone() })
    }

    // ---------- Folder (channel privat admin + Saved Messages) ----------

    fun loadFolders(onOk: (List<DriveFolder>) -> Unit, onError: (String) -> Unit) {
        // Muat daftar chat bertahap sampai habis, lalu saring channel tempat kita admin.
        fun loadMore() {
            send(TdApi.LoadChats(TdApi.ChatListMain(), 100), { loadMore() }, { collect(onOk, onError) })
        }
        loadMore()
    }

    private fun collect(onOk: (List<DriveFolder>) -> Unit, onError: (String) -> Unit) {
        send(TdApi.GetChats(TdApi.ChatListMain(), 500), { result ->
            // SEMUA chat tampil seperti di aplikasi Telegram: kontak, bot,
            // grup, channel, dan Pesan Tersimpan. Media di dalamnya bisa dibaca.
            val ordered = mutableListOf<DriveFolder?>()
            val supergroups = mutableListOf<Triple<Int, TdApi.Chat, Long>>()
            var savedIndex = -1
            result.chatIds.forEachIndexed { index, id ->
                val chat = chats[id]
                if (chat == null) {
                    send(TdApi.GetChat(id), { c -> chats[c.id] = c }, { })
                    ordered.add(null)
                    return@forEachIndexed
                }
                when (val type = chat.type) {
                    is TdApi.ChatTypeSupergroup -> {
                        ordered.add(null)
                        supergroups.add(Triple(index, chat, type.supergroupId))
                    }
                    is TdApi.ChatTypeBasicGroup -> ordered.add(
                        DriveFolder(chat.id, chat.title ?: "Grup", false, 0,
                            isGroup = true, typeLabel = "Grup", isCloud = true))
                    is TdApi.ChatTypePrivate -> {
                        if (me != null && type.userId == me!!.id) {
                            savedIndex = index
                            ordered.add(DriveFolder(chat.id, "Pesan Tersimpan", true, 1,
                                typeLabel = "Pesan Tersimpan", isCloud = true))
                        } else {
                            val user = users[type.userId]
                            val isBot = user?.type is TdApi.UserTypeBot
                            if (user == null) {
                                send(TdApi.GetUser(type.userId), { u -> users[u.id] = u }, { })
                            }
                            ordered.add(DriveFolder(chat.id, chat.title ?: "Chat", false, 0,
                                isBot = isBot,
                                typeLabel = if (isBot) "Bot" else "Kontak",
                                isCloud = isBot))
                        }
                    }
                    is TdApi.ChatTypeSecret -> ordered.add(
                        DriveFolder(chat.id, chat.title ?: "Chat rahasia", false, 0,
                            typeLabel = "Chat rahasia"))
                    else -> ordered.add(null)
                }
            }
            val finish: () -> Unit = {
                val all = ordered.filterNotNull()
                // Urutan: Pesan Tersimpan, folder cloud (grup/channel admin, bot),
                // lalu chat lain sesuai urutan terakhir aktif di Telegram.
                val sorted = all.sortedWith(
                    compareByDescending<DriveFolder> { it.isSaved }
                        .thenByDescending { it.isCloud }
                )
                onOk(sorted)
            }
            if (supergroups.isEmpty()) { finish(); return@send }
            var pending = supergroups.size
            for ((index, chat, sgId) in supergroups) {
                send(TdApi.GetSupergroup(sgId), { sg ->
                    val isAdmin = sg.status is TdApi.ChatMemberStatusCreator ||
                        sg.status is TdApi.ChatMemberStatusAdministrator
                    ordered[index] = DriveFolder(
                        chat.id, chat.title ?: "Chat", false, sg.memberCount,
                        isGroup = !sg.isChannel,
                        typeLabel = when {
                            sg.isChannel && isAdmin -> "Channel privat kamu"
                            sg.isChannel -> "Channel"
                            isAdmin -> "Grup privat kamu"
                            else -> "Grup"
                        },
                        isCloud = isAdmin || sg.usernames?.editableUsername.isNullOrBlank())
                    if (--pending == 0) finish()
                }, {
                    ordered[index] = DriveFolder(chat.id, chat.title ?: "Chat", false, 0,
                        isGroup = true, typeLabel = "Grup / Channel", isCloud = true)
                    if (--pending == 0) finish()
                })
            }
        }, onError)
    }

    fun createFolder(title: String, onOk: (DriveFolder) -> Unit, onError: (String) -> Unit) {
        send(
            TdApi.CreateNewSupergroupChat(title, false, true, "Folder FayDrive", null, 0, false),
            { chat ->
                chats[chat.id] = chat
                onOk(DriveFolder(chat.id, chat.title ?: title, false, 1))
            }, onError
        )
    }

    // ---------- File ----------

    /**
     * Muat media folder lewat pencarian per jenis, bukan riwayat biasa —
     * supaya media di dalam TOPIK grup forum (mis. Backup Data Unlimited)
     * ikut terbaca tanpa harus dipicu upload dulu.
     * offsetToken: "fromPhotoVideo|fromDocument".
     */
    fun loadFiles(chatId: Long, offsetToken: String, limit: Int,
                  onOk: (List<DriveFile>, String, Boolean) -> Unit, onError: (String) -> Unit) {
        val parts = offsetToken.split("|")
        val fromA = parts.getOrElse(0) { "0" }.toLongOrNull() ?: 0L
        val fromB = parts.getOrElse(1) { "0" }.toLongOrNull() ?: 0L
        fun search(filter: TdApi.SearchMessagesFilter, from: Long,
                   done: (List<DriveFile>, Long) -> Unit) {
            if (from == -1L) { done(emptyList(), -1L); return }
            send(TdApi.SearchChatMessages(chatId, null, "", null, from, 0, limit, filter),
                { result ->
                    val next = if (result.messages.isEmpty()) -1L else result.nextFromMessageId
                    done(result.messages.mapNotNull { toDriveFile(it) }, next)
                }, onError)
        }
        search(TdApi.SearchMessagesFilterPhotoAndVideo(), fromA) { a, nextA ->
            search(TdApi.SearchMessagesFilterDocument(), fromB) { b, nextB ->
                val merged = (a + b).distinctBy { it.messageId }
                    .sortedByDescending { it.date }
                val more = nextA != -1L || nextB != -1L
                onOk(merged, "$nextA|$nextB", more)
            }
        }
    }

    /**
     * Semua media dari seluruh akun Telegram (gambar, video, file) —
     * tanpa chat teks dan tanpa daftar kontak.
     */
    fun loadAllMedia(query: String, category: String, offset: String,
                     onOk: (List<DriveFile>, String) -> Unit, onError: (String) -> Unit) {
        fun search(filter: TdApi.SearchMessagesFilter, off: String,
                   done: (List<DriveFile>, String) -> Unit) {
            send(TdApi.SearchMessages(null, query, off, 100, filter, null, 0, 0),
                { result ->
                    done(result.messages.mapNotNull { toDriveFile(it) }, result.nextOffset ?: "")
                }, onError)
        }
        when (category) {
            "Foto" -> search(TdApi.SearchMessagesFilterPhoto(), offset, onOk)
            "Video" -> search(TdApi.SearchMessagesFilterVideo(), offset, onOk)
            "Dokumen", "Arsip", "Audio" -> search(TdApi.SearchMessagesFilterDocument(), offset, onOk)
            else -> {
                // Semua: gambar+video digabung dengan file/dokumen.
                val offParts = offset.split("|")
                val offA = offParts.getOrElse(0) { "" }
                val offB = offParts.getOrElse(1) { "" }
                search(TdApi.SearchMessagesFilterPhotoAndVideo(), offA) { a, nextA ->
                    search(TdApi.SearchMessagesFilterDocument(), offB) { b, nextB ->
                        val merged = (a + b).distinctBy { it.chatId to it.messageId }
                            .sortedByDescending { it.date }
                        val next = if (nextA.isBlank() && nextB.isBlank()) "" else "$nextA|$nextB"
                        onOk(merged, next)
                    }
                }
            }
        }
    }

    fun searchFiles(chatId: Long, query: String,
                    onOk: (List<DriveFile>) -> Unit, onError: (String) -> Unit) {
        send(
            TdApi.SearchChatMessages(chatId, null, query, null, 0, 0, 100, null),
            { result -> onOk(result.messages.mapNotNull { toDriveFile(it) }) }, onError
        )
    }

    fun deleteFile(file: DriveFile, onOk: () -> Unit, onError: (String) -> Unit) {
        send(TdApi.DeleteMessages(file.chatId, longArrayOf(file.messageId), true),
            { onOk() }, onError)
    }

    fun download(fileId: Int, onOk: (TdApi.File) -> Unit, onError: (String) -> Unit) {
        send(TdApi.DownloadFile(fileId, 32, 0, 0, false), onOk, onError)
    }

    fun upload(chatId: Long, localPath: String, name: String, mime: String,
               onOk: (TdApi.Message) -> Unit, onError: (String) -> Unit) {
        val input = TdApi.InputFileLocal(localPath)
        val caption = TdApi.FormattedText(name, emptyArray())
        val content: TdApi.InputMessageContent = when {
            mime.startsWith("image/") && mime != "image/gif" ->
                TdApi.InputMessagePhoto(input, null, intArrayOf(), 0, 0, caption, false, null, false)
            mime.startsWith("video/") ->
                TdApi.InputMessageVideo(input, null, null, 0, intArrayOf(), 0, 0, 0, true, caption, false, null, false)
            mime.startsWith("audio/") ->
                TdApi.InputMessageAudio(input, null, 0, name.substringBeforeLast('.'), "", caption)
            else ->
                TdApi.InputMessageDocument(input, null, false, caption)
        }
        send(TdApi.SendMessage(chatId, null, null, null, null, content), onOk, onError)
    }

    private val archiveExt = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "apk", "iso")

    fun toDriveFile(msg: TdApi.Message): DriveFile? {
        return when (val c = msg.content) {
            is TdApi.MessageDocument -> {
                val ext = c.document.fileName.substringAfterLast('.', "").lowercase()
                val kind = if (ext in archiveExt) DriveFile.Kind.ARCHIVE else DriveFile.Kind.DOCUMENT
                DriveFile(msg.id, msg.chatId, c.document.fileName.ifBlank { "dokumen" },
                    c.document.mimeType ?: "", c.document.document.size, msg.date,
                    c.document.document.id, kind, localPath(c.document.document), c.caption?.text ?: "",
                    c.document.thumbnail?.file?.id ?: 0, c.document.thumbnail?.file?.let { localPath(it) }, msg.isPinned)
            }
            is TdApi.MessagePhoto -> {
                val best = c.photo.sizes.maxByOrNull { it.photo.size } ?: return null
                val thumb = c.photo.sizes.minByOrNull { it.photo.size }
                val name = c.caption?.text?.ifBlank { null } ?: "foto_${msg.date}.jpg"
                DriveFile(msg.id, msg.chatId, name, "image/jpeg", best.photo.size, msg.date,
                    best.photo.id, DriveFile.Kind.PHOTO, localPath(best.photo), c.caption?.text ?: "",
                    thumb?.photo?.id ?: 0, thumb?.photo?.let { localPath(it) }, msg.isPinned)
            }
            is TdApi.MessageVideo -> {
                val name = c.video.fileName.ifBlank { c.caption?.text ?: "video_${msg.date}.mp4" }
                DriveFile(msg.id, msg.chatId, name, c.video.mimeType ?: "video/mp4",
                    c.video.video.size, msg.date, c.video.video.id,
                    DriveFile.Kind.VIDEO, localPath(c.video.video), c.caption?.text ?: "",
                    c.video.thumbnail?.file?.id ?: 0, c.video.thumbnail?.file?.let { localPath(it) }, msg.isPinned)
            }
            is TdApi.MessageAudio -> {
                val name = c.audio.fileName.ifBlank { c.caption?.text ?: "audio_${msg.date}.mp3" }
                DriveFile(msg.id, msg.chatId, name, c.audio.mimeType ?: "audio/mpeg",
                    c.audio.audio.size, msg.date, c.audio.audio.id,
                    DriveFile.Kind.AUDIO, localPath(c.audio.audio), c.caption?.text ?: "",
                    c.audio.albumCoverThumbnail?.file?.id ?: 0, c.audio.albumCoverThumbnail?.file?.let { localPath(it) }, msg.isPinned)
            }
            is TdApi.MessageAnimation -> {
                val name = c.animation.fileName.ifBlank { "animasi_${msg.date}.gif" }
                DriveFile(msg.id, msg.chatId, name, c.animation.mimeType ?: "image/gif",
                    c.animation.animation.size, msg.date, c.animation.animation.id,
                    DriveFile.Kind.PHOTO, localPath(c.animation.animation), c.caption?.text ?: "",
                    c.animation.thumbnail?.file?.id ?: 0, c.animation.thumbnail?.file?.let { localPath(it) }, msg.isPinned)
            }
            is TdApi.MessageVoiceNote -> {
                DriveFile(msg.id, msg.chatId, "suara_${msg.date}.ogg", c.voiceNote.mimeType ?: "audio/ogg",
                    c.voiceNote.voice.size, msg.date, c.voiceNote.voice.id,
                    DriveFile.Kind.AUDIO, localPath(c.voiceNote.voice), c.caption?.text ?: "")
            }
            else -> null
        }
    }

    fun pin(file: DriveFile, onOk: () -> Unit, onError: (String) -> Unit) {
        if (file.isPinned) {
            send(TdApi.UnpinChatMessage(file.chatId, file.messageId), { onOk() }, onError)
        } else {
            send(TdApi.PinChatMessage(file.chatId, file.messageId, true, false), { onOk() }, onError)
        }
    }

    /** Ganti nama = edit caption pesan (nama berkas asli di Telegram tidak bisa diubah). */
    fun rename(file: DriveFile, newName: String, onOk: () -> Unit, onError: (String) -> Unit) {
        send(TdApi.EditMessageCaption(file.chatId, file.messageId, null,
            TdApi.FormattedText(newName, emptyArray()), false), { onOk() }, onError)
    }

    fun downloadThumb(fileId: Int, onOk: (TdApi.File) -> Unit) {
        send(TdApi.DownloadFile(fileId, 16, 0, 0, false), onOk, { })
    }

    private fun localPath(f: TdApi.File): String? =
        if (f.local.isDownloadingCompleted && !f.local.path.isNullOrBlank()) f.local.path else null
}
