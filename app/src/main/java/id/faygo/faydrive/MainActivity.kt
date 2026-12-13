package id.faygo.faydrive

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * FayDrive v1.2.2 — cloud storage pribadi di akun Telegram pengguna sendiri.
 * Glassmorphism, ikon Feather (tanpa emoji), thumbnail, pemutar rapi,
 * unduhan offline di dalam aplikasi, monitor storage, unduh otomatis
 * Wi-Fi/data seluler, edit dokumen (rename/hapus/tentang/suka/pin).
 */
class MainActivity : Activity() {

    private val ink = Color.WHITE
    private val muted = Color.parseColor("#C9D6EA")
    private val accent = Color.parseColor("#38BDF8")
    private val accent2 = Color.parseColor("#818CF8")
    private val danger = Color.parseColor("#FB7185")

    private fun gradientColors(): IntArray = when (prefs().getString("tema", "samudra")) {
        "senja" -> intArrayOf(Color.parseColor("#2B1055"), Color.parseColor("#7597DE"), Color.parseColor("#B24592"))
        "hutan" -> intArrayOf(Color.parseColor("#0B3D2E"), Color.parseColor("#147D64"), Color.parseColor("#2EC4B6"))
        else -> intArrayOf(Color.parseColor("#0B1E4B"), Color.parseColor("#155E8A"), Color.parseColor("#1B9AAA"))
    }

    private fun bgDrawable() = GradientDrawable(GradientDrawable.Orientation.TL_BR, gradientColors())

    private fun glass(radius: Float = 20f, alpha: Int = 34) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(Color.argb(alpha, 255, 255, 255))
        setStroke(dp(1f), Color.argb(70, 255, 255, 255))
    }

    private fun accentBtn() = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(accent, accent2)).apply {
        cornerRadius = dp(18f).toFloat()
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun prefs() = getSharedPreferences("faydrive", Context.MODE_PRIVATE)

    private var root: FrameLayout? = null
    private var content: LinearLayout? = null
    private var banner: LinearLayout? = null
    private var bannerText: TextView? = null
    private var bannerBar: ProgressBar? = null
    private var statusPill: TextView? = null

    private var screen = "loading"
    private var currentFolder: DriveFolder? = null
    private var files: List<DriveFile> = emptyList()
    private var folderOffset = ""
    private var hasMore = false
    private var category = "Semua"
    private var query = ""
    private var gridMode = false
    private var filesBox: LinearLayout? = null
    private var mediaOffset = ""
    private var renderLimit = 80
    private var lastAuthType = ""

    private data class Transfer(val label: String, var done: Long, var total: Long, val upload: Boolean)
    private val transfers = mutableMapOf<Int, Transfer>()
    private var pendingPreview: DriveFile? = null
    private var pendingOffline: DriveFile? = null

    private val thumbBitmaps = mutableMapOf<Int, Bitmap>()
    private val thumbPending = mutableSetOf<Int>()
    private var player: MediaPlayer? = null
    private val uiHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        gridMode = prefs().getBoolean("grid", false)
        buildShell()
        TdEngine.onAuthState = { state -> onAuth(state) }
        TdEngine.onConnection = { text -> statusPill?.text = text }
        TdEngine.onFileUpdate = { file -> onFileUpdate(file) }
        TdEngine.onSendSucceeded = { msg ->
            transfers.values.removeAll { it.upload }
            refreshBanner()
            toast("Upload selesai")
            if (screen == "folder" && currentFolder?.chatId == msg.chatId) loadFolderFiles(keep = true)
        }
        TdEngine.onSendFailed = { _, err ->
            transfers.values.removeAll { it.upload }
            refreshBanner()
            toast("Upload gagal: $err")
        }
        // Realtime: media baru / terhapus / berubah langsung tercermin.
        TdEngine.onNewMessage = { msg ->
            if (screen == "folder" && currentFolder?.chatId == msg.chatId &&
                TdEngine.toDriveFile(msg) != null) loadFolderFiles(keep = true)
        }
        TdEngine.onDeleteMessages = { chatId, _ ->
            if (screen == "folder" && currentFolder?.chatId == chatId) loadFolderFiles(keep = true)
        }
        TdEngine.onMessageContent = { chatId, _ ->
            if (screen == "folder" && currentFolder?.chatId == chatId) loadFolderFiles(keep = true)
        }
        showLoading("Menyiapkan Telegram…")
        TdEngine.start(this)
        TdEngine.authState?.let { onAuth(it) }
    }

    override fun onResume() {
        super.onResume()
        // Balik dari aplikasi lain (mis. browser cari api_hash): gambar ulang
        // layar dari status terakhir supaya tidak kosong/ngehang.
        if ((content?.childCount ?: 0) == 0 || screen == "loading") {
            TdEngine.authState?.let { onAuth(it) }
            TdEngine.start(this)
        }
    }

    override fun onDestroy() {
        player?.release(); player = null
        super.onDestroy()
    }

    private fun buildShell() {
        val frame = FrameLayout(this)
        frame.background = bgDrawable()
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(22f), dp(18f), dp(110f))
        }
        scroll.addView(col)
        frame.addView(scroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glass(18f, 70)
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            visibility = View.GONE
        }
        bannerText = TextView(this).apply { setTextColor(ink); textSize = 13f }
        bannerBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8f))
            lp.topMargin = dp(8f); layoutParams = lp
        }
        b.addView(bannerText); b.addView(bannerBar)
        val blp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        blp.gravity = Gravity.BOTTOM
        blp.setMargins(dp(14f), 0, dp(14f), dp(16f))
        frame.addView(b, blp)
        root = frame; content = col; banner = b
        setContentView(frame)
    }

    private fun text(s: String, size: Float = 15f, color: Int = ink, bold: Boolean = false) =
        TextView(this).apply {
            text = s; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun spacer(h: Int) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(h.toFloat()))
    }

    private fun iconBtn(icon: String, label: String? = null, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glass(16f, 42)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            isClickable = true
            setOnClickListener { onClick() }
        }
        row.addView(IconView(this, icon, ink, 20))
        if (label != null) row.addView(text("  $label", 14f, ink, true))
        return row
    }

    private fun primaryBtn(icon: String, label: String, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = accentBtn()
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener { onClick() }
        }
        row.addView(IconView(this, icon, Color.WHITE, 20))
        row.addView(text("  $label", 15f, Color.WHITE, true))
        return row
    }

    private fun header(title: String, subtitle: String, back: (() -> Unit)?): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (back != null) {
            val b = IconView(this, "chevron-left", ink, 28)
            b.isClickable = true; b.setOnClickListener { back() }
            row.addView(b)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(text(title, 24f, ink, true))
        if (subtitle.isNotEmpty()) col.addView(text(subtitle, 13f, muted))
        row.addView(col)
        val pill = text(TdEngine.connectionText, 12f, accent, true).apply {
            background = glass(14f, 55)
            setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
        }
        statusPill = pill
        row.addView(pill)
        return row
    }

    private fun input(hint: String, password: Boolean = false, number: Boolean = false): EditText =
        EditText(this).apply {
            this.hint = hint
            setHintTextColor(Color.argb(160, 255, 255, 255))
            setTextColor(ink)
            background = glass(16f, 42)
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            inputType = when {
                password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                number -> InputType.TYPE_CLASS_NUMBER
                else -> InputType.TYPE_CLASS_TEXT
            }
        }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun fmtSize(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> String.format(Locale.US, "%.2f GB", bytes / 1e9)
        bytes >= 1_000_000 -> String.format(Locale.US, "%.1f MB", bytes / 1e6)
        bytes >= 1_000 -> String.format(Locale.US, "%.1f KB", bytes / 1e3)
        else -> "$bytes B"
    }

    private fun fmtDate(sec: Int): String =
        SimpleDateFormat("d MMM yyyy", Locale("id", "ID")).format(Date(sec * 1000L))

    private fun fmtTime(ms: Int): String {
        val s = ms / 1000
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }

    private fun kindIcon(kind: DriveFile.Kind) = when (kind) {
        DriveFile.Kind.PHOTO -> "image"
        DriveFile.Kind.VIDEO -> "film"
        DriveFile.Kind.AUDIO -> "music"
        DriveFile.Kind.ARCHIVE -> "archive"
        DriveFile.Kind.DOCUMENT -> "file"
    }

    private fun kindColor(kind: DriveFile.Kind) = when (kind) {
        DriveFile.Kind.PHOTO -> Color.parseColor("#A78BFA")
        DriveFile.Kind.VIDEO -> Color.parseColor("#38BDF8")
        DriveFile.Kind.AUDIO -> Color.parseColor("#34D399")
        DriveFile.Kind.ARCHIVE -> Color.parseColor("#F472B6")
        DriveFile.Kind.DOCUMENT -> Color.parseColor("#FBBF24")
    }

    private fun kindLabel(kind: DriveFile.Kind) = when (kind) {
        DriveFile.Kind.PHOTO -> "Foto"
        DriveFile.Kind.VIDEO -> "Video"
        DriveFile.Kind.AUDIO -> "Audio"
        DriveFile.Kind.ARCHIVE -> "Arsip"
        DriveFile.Kind.DOCUMENT -> "Dokumen"
    }

    private fun displayName(f: DriveFile): String {
        val local = prefs().getString("rename_${f.chatId}_${f.messageId}", null)
        if (!local.isNullOrBlank()) return local
        val cap = f.caption.trim()
        if (cap.isNotEmpty() && cap.contains('.') && !cap.contains(' ') && cap != f.name) return cap
        return f.name
    }

    private fun isFavorite(f: DriveFile) =
        prefs().getBoolean("fav_${f.chatId}_${f.messageId}", false)

    private fun networkKind(): String {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return "none"
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "none"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
            else -> "other"
        }
    }

    private fun autoAllowed(what: String): Boolean {
        val net = networkKind()
        if (net == "none") return false
        val key = "auto_${if (net == "wifi") "wifi" else "cell"}_$what"
        val def = when (what) {
            "thumb" -> true
            "photo" -> net == "wifi"
            else -> false
        }
        return prefs().getBoolean(key, def)
    }

    private fun refreshBanner() {
        val b = banner ?: return
        if (transfers.isEmpty()) { b.visibility = View.GONE; return }
        val shown = transfers.values.take(3).joinToString("\n") { t ->
            val pct = if (t.total > 0) (t.done * 100 / t.total).toInt() else 0
            "${if (t.upload) "Upload" else "Unduh"} ${t.label}: $pct% (${fmtSize(t.done)} / ${fmtSize(t.total)})"
        }
        bannerText?.text = if (transfers.size > 3)
            shown + "\n+${transfers.size - 3} transfer lain berjalan…"
        else shown
        val done = transfers.values.sumOf { it.done }
        val total = transfers.values.sumOf { it.total }
        bannerBar?.progress = if (total > 0) (done * 100 / total).toInt() else 0
        b.visibility = View.VISIBLE
    }

    private fun onFileUpdate(file: TdApi.File) {
        if (thumbPending.contains(file.id) && file.local.isDownloadingCompleted) {
            thumbPending.remove(file.id)
            val path = file.local.path
            if (!path.isNullOrEmpty()) {
                BitmapFactory.decodeFile(path)?.let { thumbBitmaps[file.id] = it }
                if (screen == "folder") renderFilesOnly()
            }
            return
        }
        val t = transfers[file.id] ?: return
        if (t.upload) {
            t.done = file.remote.uploadedSize
            t.total = file.size
        } else {
            t.done = file.local.downloadedSize
            t.total = file.size
        }
        refreshBanner()
        if (!t.upload && file.local.isDownloadingCompleted) {
            transfers.remove(file.id)
            refreshBanner()
            val path = file.local.path
            pendingOffline?.let { f ->
                if (f.fileId == file.id && !path.isNullOrEmpty()) {
                    pendingOffline = null
                    saveOffline(f, File(path))
                }
            }
            pendingPreview?.let { f ->
                if (f.fileId == file.id && !path.isNullOrEmpty()) {
                    pendingPreview = null
                    showPreview(f.copy(localPath = path))
                }
            }
            if (screen == "folder") renderFilesOnly()
        }
    }

    // ---------- autentikasi ----------
    private fun onAuth(state: TdApi.AuthorizationState) {
        // Status sama jangan digambar ulang (menghapus isian & memicu error).
        val type = state.javaClass.simpleName
        if (type == lastAuthType && screen != "loading") return
        lastAuthType = type
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                val apiId = Vault.get(this, "api_id")?.toIntOrNull()
                val apiHash = Vault.get(this, "api_hash")
                if (apiId == null || apiHash.isNullOrBlank()) showApiKeyScreen()
                else TdEngine.setParameters(this, apiId, apiHash) { err ->
                    toast(err); showApiKeyScreen()
                }
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> showPhoneScreen()
            is TdApi.AuthorizationStateWaitCode -> showCodeScreen(state.codeInfo)
            is TdApi.AuthorizationStateWaitPassword -> showPasswordScreen(state.passwordHint)
            is TdApi.AuthorizationStateWaitRegistration -> showRegisterScreen()
            is TdApi.AuthorizationStateReady -> {
                TdEngine.refreshMe()
                showHome()
            }
            is TdApi.AuthorizationStateClosed -> {
                if (screen != "apikey") showApiKeyScreen()
            }
            else -> showLoading("Menyiapkan Telegram…")
        }
    }

    private fun showLoading(msg: String) {
        screen = "loading"
        val c = content ?: return
        c.removeAllViews()
        c.addView(spacer(120))
        val icon = IconView(this, "cloud", accent, 72)
        icon.layoutParams = LinearLayout.LayoutParams(dp(72f), dp(72f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
        c.addView(icon)
        c.addView(text("FayDrive", 34f, ink, true).apply { gravity = Gravity.CENTER })
        c.addView(text(msg, 14f, muted).apply { gravity = Gravity.CENTER })
    }

    private fun heroCard(title: String, sub: String): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glass(24f, 46)
            setPadding(dp(20f), dp(20f), dp(20f), dp(20f))
        }
        card.addView(IconView(this, "cloud", accent, 44))
        card.addView(spacer(8))
        card.addView(text(title, 26f, ink, true))
        card.addView(text(sub, 14f, muted))
        return card
    }

    private fun showApiKeyScreen() {
        screen = "apikey"
        val c = content ?: return
        c.removeAllViews()
        c.addView(heroCard("FayDrive",
            "Cloud storage pribadi di akun Telegram kamu sendiri. File tersimpan di channel/grup privatmu, bukan di server orang lain."))
        c.addView(spacer(18))
        c.addView(text("Langkah 1 dari 3 — Kunci API Telegram", 16f, ink, true))
        c.addView(text(
            "Buka my.telegram.org, masuk, pilih API development tools, lalu buat aplikasi. " +
            "Salin api_id (angka) dan api_hash (32 huruf/angka) ke sini. Kunci ini hanya tersimpan terenkripsi di HP kamu.",
            13f, muted))
        c.addView(spacer(12))
        val idInput = input("api_id (angka)", number = true)
        val hashInput = input("api_hash (32 karakter)")
        Vault.get(this, "api_id")?.let { idInput.setText(it) }
        c.addView(idInput); c.addView(spacer(10)); c.addView(hashInput); c.addView(spacer(12))
        c.addView(iconBtn("external", "Buka my.telegram.org") {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org")))
            } catch (e: Exception) { toast("Tidak ada browser untuk membuka my.telegram.org") }
        })
        c.addView(spacer(12))
        c.addView(primaryBtn("key", "Simpan & lanjut") {
            val id = idInput.text.toString().filter { it.isDigit() }
            val hash = hashInput.text.toString().replace(Regex("\\s"), "").lowercase()
            when {
                id.isBlank() -> toast("api_id masih kosong")
                hash.length != 32 -> toast("api_hash harus 32 karakter, yang kamu masukkan ${hash.length} karakter. Salin ulang dari my.telegram.org.")
                !hash.all { it in '0'..'9' || it in 'a'..'f' } ->
                    toast("api_hash hanya berisi angka dan huruf a-f. Cek lagi salinannya.")
                else -> {
                    Vault.put(this, "api_id", id)
                    Vault.put(this, "api_hash", hash)
                    showLoading("Menghubungkan ke Telegram…")
                    lastAuthType = ""
                    TdEngine.setParameters(this, id.toInt(), hash) { err ->
                        if (err.contains("Unexpected")) {
                            // Parameter sudah terpasang: minta status terbaru saja.
                            TdEngine.start(this)
                        } else {
                            toast(err); showApiKeyScreen()
                        }
                    }
                }
            }
        })
    }

    private fun showPhoneScreen() {
        screen = "phone"
        val c = content ?: return
        c.removeAllViews()
        c.addView(heroCard("Masuk dengan Telegram",
            "Langkah 2 dari 3 — nomor HP akun Telegram kamu. Kode verifikasi dikirim Telegram ke aplikasi Telegram kamu."))
        c.addView(spacer(16))
        val phone = input("Nomor HP, contoh +62812…")
        phone.inputType = InputType.TYPE_CLASS_PHONE
        c.addView(phone); c.addView(spacer(14))
        c.addView(primaryBtn("smartphone", "Kirim kode verifikasi") {
            val num = phone.text.toString().replace(Regex("[\\s-]"), "")
            if (num.length < 9) { toast("Nomor HP belum lengkap"); return@primaryBtn }
            showLoading("Mengirim kode…")
            TdEngine.send(TdApi.SetAuthenticationPhoneNumber(num, null), { }, { err ->
                if (err.contains("api_id") || err.contains("api_hash")) {
                    toast(err); showApiKeyScreen()
                } else { toast(err); showPhoneScreen() }
            })
        })
        c.addView(spacer(12))
        c.addView(iconBtn("key", "Ganti api_id / api_hash") { confirmResetCredentials() })
    }

    private fun confirmResetCredentials() {
        AlertDialog.Builder(this)
            .setTitle("Ganti api_id / api_hash?")
            .setMessage("Kunci API dan sesi login di HP ini dihapus, lalu aplikasi mulai ulang. File di Telegram kamu tidak terpengaruh.")
            .setPositiveButton("Ya, ganti") { _, _ -> resetCredentials() }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun resetCredentials() {
        TdEngine.logout {
            Vault.remove(this, "api_id")
            Vault.remove(this, "api_hash")
            Vault.remove(this, "db_key")
            File(filesDir, "tdlib").deleteRecursively()
            File(filesDir, "tdfiles").deleteRecursively()
            restartApp()
        }
    }

    private fun restartApp() {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        intent?.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        Runtime.getRuntime().exit(0)
    }

    private fun showCodeScreen(info: TdApi.AuthenticationCodeInfo?) {
        screen = "code"
        val c = content ?: return
        c.removeAllViews()
        c.addView(heroCard("Kode verifikasi",
            "Langkah 3 dari 3 — kode dikirim ke ${info?.phoneNumber ?: "nomor kamu"} lewat aplikasi Telegram."))
        c.addView(spacer(16))
        val code = input("Kode verifikasi", number = true)
        c.addView(code); c.addView(spacer(14))
        c.addView(primaryBtn("check", "Verifikasi") {
            val v = code.text.toString().trim()
            if (v.isBlank()) { toast("Kode masih kosong"); return@primaryBtn }
            showLoading("Memverifikasi…")
            TdEngine.send(TdApi.CheckAuthenticationCode(v), { }, { err -> toast(err); showCodeScreen(info) })
        })
    }

    private fun showPasswordScreen(hint: String?) {
        screen = "password"
        val c = content ?: return
        c.removeAllViews()
        c.addView(heroCard("Verifikasi dua langkah",
            "Akun kamu memakai password tambahan${if (!hint.isNullOrBlank()) " (petunjuk: $hint)" else ""}."))
        c.addView(spacer(16))
        val pw = input("Password dua langkah", password = true)
        c.addView(pw); c.addView(spacer(14))
        c.addView(primaryBtn("lock", "Masuk") {
            showLoading("Memeriksa password…")
            TdEngine.send(TdApi.CheckAuthenticationPassword(pw.text.toString()), { },
                { err -> toast(err); showPasswordScreen(hint) })
        })
    }

    private fun showRegisterScreen() {
        screen = "register"
        val c = content ?: return
        c.removeAllViews()
        c.addView(heroCard("Buat akun Telegram", "Nomor ini belum terdaftar. Isi nama untuk mendaftar."))
        c.addView(spacer(16))
        val first = input("Nama depan")
        val last = input("Nama belakang (boleh kosong)")
        c.addView(first); c.addView(spacer(10)); c.addView(last); c.addView(spacer(14))
        c.addView(primaryBtn("user", "Daftar") {
            TdEngine.send(TdApi.RegisterUser(first.text.toString().trim(),
                last.text.toString().trim(), false), { },
                { err -> toast(err); showRegisterScreen() })
        })
    }

    // ---------- beranda ----------
    private fun showHome() {
        screen = "home"
        currentFolder = null
        val c = content ?: return
        c.removeAllViews()
        c.addView(header("FayDrive", "Cloud Telegram kamu", null))
        c.addView(spacer(14))
        val me = TdEngine.me
        val name = listOfNotNull(me?.firstName, me?.lastName).joinToString(" ").ifBlank { "Akun Telegram" }
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glass(22f, 46)
            setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
        }
        hero.addView(IconView(this, "cloud", accent, 40))
        val hc = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(14f), 0, 0, 0)
        }
        hc.addView(text(name, 17f, ink, true))
        hc.addView(text(
            if (!me?.usernames?.editableUsername.isNullOrBlank()) "@${me?.usernames?.editableUsername}"
            else "Tersimpan aman di akun Telegram kamu", 13f, muted))
        hero.addView(hc)
        c.addView(hero)
        c.addView(spacer(14))

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val b1 = iconBtn("plus", "Folder baru") { showCreateFolder() }
        val b2 = iconBtn("download", "Unduhan") { showDownloads() }
        val b3 = iconBtn("settings", "Pengaturan") { showSettings() }
        listOf(b1, b2, b3).forEachIndexed { i, b ->
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) leftMargin = dp(8f)
            }
            actions.addView(b)
        }
        c.addView(actions)
        c.addView(spacer(18))
        c.addView(primaryBtn("image", "Semua Media — gambar, video, file") {
            openFolder(DriveFolder(0, "Semua Media", false, 0,
                typeLabel = "Semua media dari Telegram kamu", isCloud = true))
        })
        c.addView(spacer(16))
        c.addView(text("Folder cloud", 17f, ink, true))
        c.addView(text("Folder cloud kamu saja. Semua gambar, video, dan file dari seluruh Telegram ada di tombol Semua Media.", 13f, muted))
        c.addView(spacer(10))
        val chatSearch = input("Cari folder cloud…")
        c.addView(chatSearch)
        c.addView(spacer(10))
        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listBox.addView(text("Memuat chat…", 14f, muted))
        c.addView(listBox)
        var allFolders: List<DriveFolder> = emptyList()
        fun renderFolders() {
            val q = chatSearch.text.toString().trim().lowercase()
            val cloudOnly = allFolders.filter { it.isSaved || it.isCloud }
            val shown = if (q.isBlank()) cloudOnly
                else cloudOnly.filter { it.title.lowercase().contains(q) }
            listBox.removeAllViews()
            if (shown.isEmpty()) {
                listBox.addView(text("Tidak ada chat yang cocok.", 14f, muted))
                return
            }
            shown.forEach { folder -> listBox.addView(folderCard(folder)) }
        }
        chatSearch.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { renderFolders() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c2: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c2: Int) {}
        })

        TdEngine.loadFolders({ folders ->
            if (screen != "home") return@loadFolders
            allFolders = folders
            renderFolders()
        }, { err -> toast(err) })
    }

    private fun folderCard(folder: DriveFolder): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glass(20f, 40)
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            isClickable = true
            setOnClickListener { openFolder(folder) }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            }
        }
        card.addView(IconView(this,
            when { folder.isSaved -> "bookmark"; folder.isBot -> "user"; else -> "folder" },
            accent, 30))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(14f), 0, 0, 0)
        }
        col.addView(text(folder.title, 16f, ink, true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        col.addView(text(
            folder.typeLabel.ifBlank { "Chat" } +
            if (folder.memberCount > 1) " • ${folder.memberCount} anggota" else "",
            13f, muted))
        card.addView(col)
        card.addView(IconView(this, "chevron-right", muted, 22))
        return card
    }

    private fun showCreateFolder() {
        val nameInput = input("Nama folder, contoh: Backup Foto")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(10f), dp(20f), 0)
            addView(nameInput)
        }
        AlertDialog.Builder(this)
            .setTitle("Folder baru")
            .setMessage("Folder dibuat sebagai channel privat di akun Telegram kamu. Hanya kamu yang bisa melihatnya.")
            .setView(box)
            .setPositiveButton("Buat") { _, _ ->
                val name = nameInput.text.toString().trim()
                if (name.isBlank()) { toast("Nama folder masih kosong"); return@setPositiveButton }
                TdEngine.createFolder(name, { folder ->
                    toast("Folder \"$name\" dibuat")
                    openFolder(folder)
                }, { err -> toast(err) })
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---------- folder ----------
    private fun openFolder(folder: DriveFolder) {
        currentFolder = folder
        category = "Semua"; query = ""
        files = emptyList(); folderOffset = ""; hasMore = false; mediaOffset = ""; renderLimit = 80
        showFolder()
        loadFolderFiles()
    }

    private fun showFolder() {
        val folder = currentFolder ?: return
        screen = "folder"
        val c = content ?: return
        c.removeAllViews()
        c.addView(header(folder.title, folder.typeLabel.ifBlank { "Chat" }) { showHome() })
        c.addView(spacer(12))

        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val search = input("Cari file di folder ini…")
        search.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        search.setText(query)
        search.setOnEditorActionListener { _, _, _ ->
            query = search.text.toString().trim()
            if (query.isBlank()) loadFolderFiles() else searchInFolder()
            true
        }
        searchRow.addView(search)
        val toggle = iconBtn(if (gridMode) "list" else "grid") {
            gridMode = !gridMode
            prefs().edit().putBoolean("grid", gridMode).apply()
            showFolder(); renderFilesOnly()
        }
        toggle.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(8f)
        }
        searchRow.addView(toggle)
        c.addView(searchRow)
        c.addView(spacer(10))

        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Semua", "Dokumen", "Foto", "Video", "Audio", "Arsip", "Suka").forEach { cat ->
            val chip = text(cat, 13f, if (cat == category) Color.WHITE else muted, cat == category).apply {
                background = if (cat == category) accentBtn() else glass(16f, 36)
                setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = dp(6f)
                }
                setOnClickListener {
                    category = cat; showFolder()
                    if (currentFolder?.chatId == 0L) loadFolderFiles() else renderFilesOnly()
                }
            }
            chips.addView(chip)
        }
        val chipScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        }
        c.addView(chipScroll)
        c.addView(spacer(12))

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        filesBox = box
        c.addView(box)
        c.addView(spacer(14))
        if (folder.chatId != 0L) {
            c.addView(primaryBtn("upload", "Upload file ke folder ini") { pickFiles() })
        }
    }

    /** Monitor storage: kapsul warna-warni, kategori terbesar di atas. */
    private fun storageMonitor(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glass(20f, 42)
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            }
        }
        val byKind = files.groupBy { it.kind }
            .map { (kind, list) -> Triple(kind, list.size, list.sumOf { it.size }) }
            .sortedByDescending { it.third }
        val totalSize = files.sumOf { it.size }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(IconView(this, "hard-drive", accent, 20))
        titleRow.addView(text("  Monitor storage", 15f, ink, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        titleRow.addView(text("${files.size} media • ${fmtSize(totalSize)}", 13f, muted, true))
        card.addView(titleRow)
        card.addView(spacer(10))

        if (totalSize > 0) {
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = glass(12f, 30)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(18f))
            }
            byKind.forEach { (kind, _, size) ->
                val seg = View(this).apply {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(9f).toFloat()
                        setColor(kindColor(kind))
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.MATCH_PARENT,
                        (size.toFloat() / totalSize).coerceAtLeast(0.02f))
                }
                bar.addView(seg)
            }
            card.addView(bar)
            card.addView(spacer(10))
            byKind.forEach { (kind, count, size) ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(3f), 0, dp(3f))
                }
                val dotView = View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(kindColor(kind))
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(12f), dp(12f))
                }
                row.addView(dotView)
                row.addView(text("  ${kindLabel(kind)}", 14f, ink, true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                val pct = if (totalSize > 0) size * 100 / totalSize else 0
                row.addView(text("$count file • ${fmtSize(size)} • $pct%", 13f, muted))
                card.addView(row)
            }
        } else {
            card.addView(text("Belum ada media di folder ini.", 13f, muted))
        }
        return card
    }

    private fun loadFolderFiles(keep: Boolean = false) {
        val folder = currentFolder ?: return
        if (!keep) renderFilesOnly(loading = true)
        if (folder.chatId == 0L) {
            mediaOffset = ""
            TdEngine.loadAllMedia(query, category, "", { loaded, next ->
                if (screen != "folder" || currentFolder?.chatId != 0L) return@loadAllMedia
                files = loaded
                mediaOffset = next
                hasMore = next.isNotBlank()
                renderFilesOnly()
                autoDownloadPass()
            }, { err -> toast(err) })
            return
        }
        folderOffset = ""
        TdEngine.loadFiles(folder.chatId, "", 100, { loaded, next, more ->
            if (screen != "folder" || currentFolder?.chatId != folder.chatId) return@loadFiles
            files = loaded
            folderOffset = next
            hasMore = more
            renderFilesOnly()
            autoDownloadPass()
        }, { err -> toast(err) })
    }

    private fun loadMoreFiles() {
        val folder = currentFolder ?: return
        if (folder.chatId == 0L) {
            if (mediaOffset.isBlank()) return
            TdEngine.loadAllMedia(query, category, mediaOffset, { loaded, next ->
                val known = files.map { it.chatId to it.messageId }.toSet()
                files = files + loaded.filter { (it.chatId to it.messageId) !in known }
                mediaOffset = next
                hasMore = next.isNotBlank()
                renderFilesOnly()
                autoDownloadPass()
            }, { err -> toast(err) })
            return
        }
        TdEngine.loadFiles(folder.chatId, folderOffset, 100, { loaded, next, more ->
            val known = files.map { it.messageId }.toSet()
            files = files + loaded.filter { it.messageId !in known }
            folderOffset = next
            hasMore = more
            renderFilesOnly()
            autoDownloadPass()
        }, { err -> toast(err) })
    }

    private fun searchInFolder() {
        val folder = currentFolder ?: return
        if (folder.chatId == 0L) { loadFolderFiles(); return }
        renderFilesOnly(loading = true)
        TdEngine.searchFiles(folder.chatId, query, { loaded ->
            files = loaded
            hasMore = false
            renderFilesOnly()
        }, { err -> toast(err) })
    }

    private fun visibleFiles(): List<DriveFile> {
        val filtered = when (category) {
            "Dokumen" -> files.filter { it.kind == DriveFile.Kind.DOCUMENT }
            "Foto" -> files.filter { it.kind == DriveFile.Kind.PHOTO }
            "Video" -> files.filter { it.kind == DriveFile.Kind.VIDEO }
            "Audio" -> files.filter { it.kind == DriveFile.Kind.AUDIO }
            "Arsip" -> files.filter { it.kind == DriveFile.Kind.ARCHIVE }
            "Suka" -> files.filter { isFavorite(it) }
            else -> files
        }
        // yang dipin selalu di atas
        return filtered.sortedByDescending { it.isPinned }
    }

    private fun renderFilesOnly(loading: Boolean = false) {
        val box = filesBox ?: return
        if (screen != "folder") return
        box.removeAllViews()
        box.addView(storageMonitor())
        if (loading && files.isEmpty()) {
            box.addView(text("Memuat media…", 14f, muted))
            return
        }
        val visible = visibleFiles()
        if (visible.isEmpty()) {
            box.addView(text(
                if (query.isNotBlank()) "Tidak ada file yang cocok dengan \"$query\"."
                else "Belum ada file di kategori ini. Upload file pertamamu di bawah.",
                14f, muted))
            return
        }
        val shown = visible.take(renderLimit)
        if (gridMode) {
            val grid = GridLayout(this).apply { columnCount = 3 }
            shown.forEach { f -> grid.addView(gridCell(f)) }
            box.addView(grid)
        } else {
            shown.forEach { f -> box.addView(fileRow(f)) }
        }
        if (visible.size > shown.size) {
            box.addView(spacer(6))
            box.addView(iconBtn("refresh",
                "Tampilkan lagi (${visible.size - shown.size} tersisa)") {
                renderLimit += 80
                renderFilesOnly()
            })
        }
        if (hasMore && query.isBlank()) {
            box.addView(spacer(6))
            box.addView(iconBtn("refresh", "Muat file lebih lama") { loadMoreFiles() })
        }
    }

    private fun thumbView(f: DriveFile, sizeDp: Int): View {
        val frame = FrameLayout(this).apply {
            background = glass(14f, 38)
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp.toFloat()), dp(sizeDp.toFloat()))
        }
        val bmp = thumbBitmaps[f.thumbFileId]
            ?: f.thumbLocalPath?.let { BitmapFactory.decodeFile(it) }
            ?: if (f.kind == DriveFile.Kind.PHOTO) f.localPath?.let { decodeSampled(it, 300) } else null
        if (bmp != null) {
            if (f.thumbFileId != 0) thumbBitmaps[f.thumbFileId] = bmp
            frame.addView(ImageView(this).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            })
            if (f.kind == DriveFile.Kind.VIDEO) {
                val play = IconView(this, "play", Color.WHITE, 22)
                play.layoutParams = FrameLayout.LayoutParams(dp(22f), dp(22f)).apply {
                    gravity = Gravity.CENTER
                }
                frame.addView(play)
            }
        } else {
            val icon = IconView(this, kindIcon(f.kind), kindColor(f.kind), (sizeDp * 0.5).toInt())
            icon.layoutParams = FrameLayout.LayoutParams(
                dp(sizeDp * 0.5f), dp(sizeDp * 0.5f)).apply { gravity = Gravity.CENTER }
            frame.addView(icon)
            maybeFetchThumb(f)
        }
        return frame
    }

    private fun maybeFetchThumb(f: DriveFile) {
        if (f.thumbFileId == 0 || thumbPending.contains(f.thumbFileId)) return
        if (thumbBitmaps.containsKey(f.thumbFileId)) return
        if (!autoAllowed("thumb")) return
        thumbPending.add(f.thumbFileId)
        TdEngine.downloadThumb(f.thumbFileId) { }
    }

    private fun decodeSampled(path: String, maxPx: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        var sample = 1
        while (opts.outWidth / sample > maxPx || opts.outHeight / sample > maxPx) sample *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun badges(f: DriveFile): String {
        val parts = mutableListOf("${fmtSize(f.size)} • ${fmtDate(f.date)}")
        if (f.isPinned) parts.add("Dipin")
        if (isFavorite(f)) parts.add("Disukai")
        if (offlineEntry(f) != null) parts.add("Offline")
        else if (f.localPath != null) parts.add("Di HP")
        return parts.joinToString(" • ")
    }

    private fun fileRow(f: DriveFile): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glass(18f, 38)
            setPadding(dp(12f), dp(10f), dp(8f), dp(10f))
            isClickable = true
            setOnClickListener { openFile(f) }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        card.addView(thumbView(f, 56))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(12f), 0, dp(4f), 0)
        }
        col.addView(text(displayName(f), 14f, ink, true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        col.addView(text(badges(f), 12f, muted))
        card.addView(col)
        val more = IconView(this, "more", muted, 24)
        more.isClickable = true
        more.setOnClickListener { showFileMenu(f) }
        card.addView(more)
        return card
    }

    private fun gridCell(f: DriveFile): View {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glass(16f, 38)
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            isClickable = true
            setOnClickListener { openFile(f) }
            val w = (resources.displayMetrics.widthPixels - dp(36f)) / 3
            layoutParams = GridLayout.LayoutParams().apply {
                width = w - dp(6f)
                setMargins(dp(3f), dp(3f), dp(3f), dp(3f))
            }
        }
        cell.addView(thumbView(f, 92))
        cell.addView(spacer(6))
        cell.addView(text(displayName(f), 12f, ink, true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        cell.addView(text(fmtSize(f.size), 11f, muted))
        cell.setOnLongClickListener { showFileMenu(f); true }
        return cell
    }

    /** Unduh otomatis ala Telegram sesuai pengaturan Wi-Fi/data seluler. */
    private fun autoDownloadPass() {
        var started = 0
        files.forEach { f ->
            if (started >= 20) return@forEach
            maybeFetchThumb(f)
            val what = when (f.kind) {
                DriveFile.Kind.PHOTO -> "photo"
                DriveFile.Kind.VIDEO -> "video"
                else -> "file"
            }
            if (currentFolder?.chatId != 0L && f.localPath == null && offlineEntry(f) == null &&
                !transfers.containsKey(f.fileId) && autoAllowed(what)) {
                started++
                startDownload(f, label = displayName(f))
            }
        }
    }

    private fun startDownload(f: DriveFile, label: String) {
        transfers[f.fileId] = Transfer(label, 0, f.size, upload = false)
        refreshBanner()
        TdEngine.download(f.fileId, { }, { err ->
            transfers.remove(f.fileId); refreshBanner(); toast(err)
        })
    }

    // ---------- menu edit dokumen ----------
    private fun showFileMenu(f: DriveFile) {
        val fav = isFavorite(f)
        val offline = offlineEntry(f) != null
        val items = arrayOf(
            "Buka / putar",
            "Rename",
            if (fav) "Hapus dari suka" else "Suka",
            if (f.isPinned) "Lepas pin" else "Pin di folder",
            if (offline) "Sudah offline — buka Unduhan" else "Unduh untuk offline",
            "Tentang (path storage)",
            "Buka dengan aplikasi lain",
            "Hapus dari folder"
        )
        AlertDialog.Builder(this)
            .setTitle(displayName(f))
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openFile(f)
                    1 -> showRename(f)
                    2 -> {
                        prefs().edit().putBoolean("fav_${f.chatId}_${f.messageId}", !fav).apply()
                        toast(if (!fav) "Ditambahkan ke suka" else "Dihapus dari suka")
                        renderFilesOnly()
                    }
                    3 -> TdEngine.pin(f, {
                        toast(if (f.isPinned) "Pin dilepas" else "File dipin")
                        loadFolderFiles(keep = true)
                    }, { err -> toast(err) })
                    4 -> if (offline) showDownloads() else downloadOffline(f)
                    5 -> showAbout(f)
                    6 -> openExternal(f)
                    7 -> confirmDelete(f)
                }
            }
            .show()
    }

    private fun showRename(f: DriveFile) {
        val nameInput = input("Nama baru")
        nameInput.setText(displayName(f))
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(10f), dp(20f), 0)
            addView(nameInput)
        }
        AlertDialog.Builder(this)
            .setTitle("Rename file")
            .setMessage("Nama baru disimpan sebagai caption pesan di Telegram, jadi ikut terbaca di aplikasi Telegram juga.")
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                val newName = nameInput.text.toString().trim()
                if (newName.isBlank()) { toast("Nama masih kosong"); return@setPositiveButton }
                prefs().edit().putString("rename_${f.chatId}_${f.messageId}", newName).apply()
                TdEngine.rename(f, newName, {
                    toast("Nama diganti jadi \"$newName\"")
                    loadFolderFiles(keep = true)
                }, {
                    toast("Nama diganti di aplikasi ini (caption Telegram tidak bisa diubah untuk pesan ini)")
                    renderFilesOnly()
                })
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showAbout(f: DriveFile) {
        val folder = currentFolder
        val off = offlineEntry(f)
        val lines = listOf(
            "Nama: ${displayName(f)}",
            "Nama asli: ${f.name}",
            "Jenis: ${kindLabel(f.kind)} (${f.mime})",
            "Ukuran: ${fmtSize(f.size)}",
            "Tanggal: ${fmtDate(f.date)}",
            "Folder: ${folder?.title ?: "-"}",
            "Path storage Telegram: telegram://chat/${f.chatId}/message/${f.messageId}",
            "Cache di HP: ${f.localPath ?: "belum diunduh"}",
            "Offline di aplikasi: ${off?.optString("path") ?: "belum diunduh"}",
            "Status: ${badges(f)}"
        )
        AlertDialog.Builder(this)
            .setTitle("Tentang file")
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun confirmDelete(f: DriveFile) {
        AlertDialog.Builder(this)
            .setTitle("Hapus file?")
            .setMessage("\"${displayName(f)}\" dihapus permanen dari folder Telegram ini. Tidak bisa dikembalikan.")
            .setPositiveButton("Hapus") { _, _ ->
                TdEngine.deleteFile(f, {
                    toast("File dihapus")
                    files = files.filter { it.messageId != f.messageId }
                    renderFilesOnly()
                }, { err -> toast(err) })
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---------- offline di dalam aplikasi ----------
    private fun offlineDir() = File(filesDir, "offline").apply { mkdirs() }
    private fun offlineIndexFile() = File(filesDir, "offline-index.json")

    private fun offlineList(): JSONArray = try {
        if (offlineIndexFile().exists()) JSONArray(offlineIndexFile().readText()) else JSONArray()
    } catch (e: Exception) { JSONArray() }

    private fun saveOfflineIndex(arr: JSONArray) {
        offlineIndexFile().writeText(arr.toString())
    }

    private fun offlineEntry(f: DriveFile): JSONObject? {
        val arr = offlineList()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optLong("chatId") == f.chatId && o.optLong("messageId") == f.messageId &&
                File(o.optString("path")).exists()) return o
        }
        return null
    }

    private fun downloadOffline(f: DriveFile) {
        if (f.localPath != null && File(f.localPath).exists()) {
            saveOffline(f, File(f.localPath))
            return
        }
        pendingOffline = f
        toast("Mengunduh ke dalam aplikasi… lihat progres di bawah")
        startDownload(f, displayName(f))
    }

    private fun saveOffline(f: DriveFile, source: File) {
        Thread {
            try {
                val safe = displayName(f).replace(Regex("[^A-Za-z0-9._-]"), "_")
                val dest = File(offlineDir(), "${f.chatId}_${f.messageId}_$safe")
                source.copyTo(dest, overwrite = true)
                val arr = offlineList()
                val kept = JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (!(o.optLong("chatId") == f.chatId && o.optLong("messageId") == f.messageId)) {
                        kept.put(o)
                    }
                }
                kept.put(JSONObject().apply {
                    put("chatId", f.chatId)
                    put("messageId", f.messageId)
                    put("name", displayName(f))
                    put("mime", f.mime)
                    put("kind", f.kind.name)
                    put("size", dest.length())
                    put("date", f.date)
                    put("path", dest.absolutePath)
                    put("folder", currentFolder?.title ?: "")
                })
                saveOfflineIndex(kept)
                runOnUiThread {
                    toast("Tersimpan offline di aplikasi. Buka halaman Unduhan untuk memutar atau menyimpan ke HP.")
                    if (screen == "folder") renderFilesOnly()
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Gagal menyimpan offline: ${e.message}") }
            }
        }.start()
    }

    private fun showDownloads() {
        screen = "downloads"
        val c = content ?: return
        c.removeAllViews()
        c.addView(header("Unduhan", "Media offline di dalam aplikasi") {
            if (currentFolder != null) { showFolder(); renderFilesOnly() } else showHome()
        })
        c.addView(spacer(12))
        val arr = offlineList()
        if (arr.length() == 0) {
            c.addView(text("Belum ada unduhan offline. Di folder, ketuk titik tiga pada file lalu pilih \"Unduh untuk offline\".", 14f, muted))
            return
        }
        var total = 0L
        for (i in 0 until arr.length()) total += arr.optJSONObject(i)?.optLong("size") ?: 0
        c.addView(text("${arr.length()} file • ${fmtSize(total)} di dalam aplikasi", 13f, muted, true))
        c.addView(spacer(10))
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val kind = try { DriveFile.Kind.valueOf(o.optString("kind")) }
                catch (e: Exception) { DriveFile.Kind.DOCUMENT }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = glass(18f, 38)
                setPadding(dp(12f), dp(10f), dp(8f), dp(10f))
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8f)
                }
                setOnClickListener { playOffline(o) }
            }
            card.addView(IconView(this, kindIcon(kind), kindColor(kind), 30))
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setPadding(dp(12f), 0, dp(4f), 0)
            }
            col.addView(text(o.optString("name"), 14f, ink, true).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            col.addView(text(
                "${fmtSize(o.optLong("size"))} • ${o.optString("folder")} • offline",
                12f, muted))
            card.addView(col)
            val more = IconView(this, "more", muted, 24)
            more.isClickable = true
            more.setOnClickListener { offlineMenu(o) }
            card.addView(more)
            c.addView(card)
        }
    }

    private fun offlineMenu(o: JSONObject) {
        AlertDialog.Builder(this)
            .setTitle(o.optString("name"))
            .setItems(arrayOf("Putar / lihat offline", "Simpan ke HP", "Hapus dari aplikasi")) { _, which ->
                when (which) {
                    0 -> playOffline(o)
                    1 -> saveToPhone(File(o.optString("path")), o.optString("name"), o.optString("mime"))
                    2 -> {
                        File(o.optString("path")).delete()
                        val arr = offlineList()
                        val kept = JSONArray()
                        for (i in 0 until arr.length()) {
                            val e = arr.optJSONObject(i) ?: continue
                            if (e.optString("path") != o.optString("path")) kept.put(e)
                        }
                        saveOfflineIndex(kept)
                        toast("Dihapus dari aplikasi")
                        showDownloads()
                    }
                }
            }
            .show()
    }

    private fun playOffline(o: JSONObject) {
        val kind = try { DriveFile.Kind.valueOf(o.optString("kind")) }
            catch (e: Exception) { DriveFile.Kind.DOCUMENT }
        val f = DriveFile(
            o.optLong("messageId"), o.optLong("chatId"), o.optString("name"),
            o.optString("mime"), o.optLong("size"), o.optInt("date"), 0, kind,
            o.optString("path"), "")
        showPreview(f, fromDownloads = true)
    }

    private fun saveToPhone(source: File, name: String, mime: String) {
        if (!source.exists()) { toast("File offline tidak ditemukan"); return }
        Thread {
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name)
                        put(MediaStore.Downloads.MIME_TYPE, mime.ifBlank { "application/octet-stream" })
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/FayDrive")
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw Exception("tidak bisa membuat file di Download")
                    contentResolver.openOutputStream(uri)?.use { out ->
                        source.inputStream().use { it.copyTo(out) }
                    }
                } else {
                    val dir = File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "FayDrive").apply { mkdirs() }
                    source.copyTo(File(dir, name), overwrite = true)
                }
                runOnUiThread { toast("Tersimpan ke HP di Download/FayDrive/$name") }
            } catch (e: Exception) {
                runOnUiThread { toast("Gagal menyimpan ke HP: ${e.message}") }
            }
        }.start()
    }

    // ---------- buka & pemutar ----------
    private fun openFile(f: DriveFile) {
        val off = offlineEntry(f)
        when {
            off != null -> showPreview(f.copy(localPath = off.optString("path")))
            f.localPath != null && File(f.localPath).exists() -> showPreview(f)
            else -> {
                pendingPreview = f
                toast("Mengunduh untuk diputar… progres di bawah")
                startDownload(f, displayName(f))
            }
        }
    }

    private fun showPreview(f: DriveFile, fromDownloads: Boolean = false) {
        screen = "preview"
        player?.release(); player = null
        val c = content ?: return
        c.removeAllViews()
        c.addView(header(displayName(f), "${fmtSize(f.size)} • ${fmtDate(f.date)}") {
            player?.release(); player = null
            if (fromDownloads) showDownloads()
            else { showFolder(); renderFilesOnly() }
        })
        c.addView(spacer(14))
        val path = f.localPath
        if (path == null || !File(path).exists()) {
            c.addView(text("File belum terunduh.", 14f, muted))
            return
        }
        val stage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glass(22f, 42)
            setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
        }
        when (f.kind) {
            DriveFile.Kind.PHOTO -> {
                val bmp = decodeSampled(path, 1600)
                if (bmp != null) {
                    stage.addView(ImageView(this).apply {
                        setImageBitmap(bmp)
                        adjustViewBounds = true
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    })
                } else stage.addView(text("Gambar tidak bisa ditampilkan di sini.", 14f, muted))
            }
            DriveFile.Kind.VIDEO -> stage.addView(videoPlayer(path))
            DriveFile.Kind.AUDIO -> stage.addView(audioPlayer(path, f))
            else -> {
                if (f.mime == "application/pdf") stage.addView(pdfView(path))
                else if (f.mime.startsWith("text/") || displayName(f).endsWith(".txt")) {
                    val txt = try { File(path).readText().take(20000) } catch (e: Exception) { "" }
                    stage.addView(text(txt.ifBlank { "Isi teks kosong." }, 13f, ink))
                } else {
                    val icon = IconView(this, kindIcon(f.kind), kindColor(f.kind), 64)
                    icon.layoutParams = LinearLayout.LayoutParams(dp(64f), dp(64f)).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                    stage.addView(icon)
                    stage.addView(text(
                        "Pratinjau ${kindLabel(f.kind).lowercase()} dibuka dengan aplikasi lain di HP kamu.",
                        13f, muted).apply { gravity = Gravity.CENTER })
                }
            }
        }
        c.addView(stage)
        c.addView(spacer(14))

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val favBtn = iconBtn(if (isFavorite(f)) "heart-fill" else "heart",
            if (isFavorite(f)) "Disukai" else "Suka") {
            prefs().edit().putBoolean("fav_${f.chatId}_${f.messageId}", !isFavorite(f)).apply()
            showPreview(f, fromDownloads)
        }
        val pinBtn = iconBtn("pin", if (f.isPinned) "Lepas pin" else "Pin") {
            TdEngine.pin(f, {
                toast(if (f.isPinned) "Pin dilepas" else "File dipin")
                loadFolderFiles(keep = true)
            }, { err -> toast(err) })
        }
        val infoBtn = iconBtn("info", "Tentang") { showAbout(f) }
        listOf(favBtn, pinBtn, infoBtn).forEachIndexed { i, b ->
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) leftMargin = dp(8f)
            }
            row1.addView(b)
        }
        c.addView(row1)
        c.addView(spacer(10))
        if (offlineEntry(f) == null && !fromDownloads) {
            c.addView(primaryBtn("download", "Unduh untuk offline") { downloadOffline(f) })
            c.addView(spacer(10))
        }
        c.addView(iconBtn("external", "Buka dengan aplikasi lain") { openExternal(f) })
        c.addView(spacer(10))
        c.addView(iconBtn("edit", "Rename") { showRename(f) })
        c.addView(spacer(10))
        c.addView(iconBtn("trash", "Hapus dari folder") { confirmDelete(f) })
    }

    private fun videoPlayer(path: String): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val vv = VideoView(this)
        vv.setVideoPath(path)
        vv.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(240f))
        box.addView(vv)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, 0)
        }
        val playIcon = FrameLayout(this)
        var playing = false
        fun refreshIcon() {
            playIcon.removeAllViews()
            playIcon.addView(IconView(this, if (playing) "pause" else "play", ink, 30))
        }
        refreshIcon()
        playIcon.isClickable = true
        playIcon.setOnClickListener {
            if (vv.isPlaying) { vv.pause(); playing = false }
            else { vv.start(); playing = true }
            refreshIcon()
        }
        val timeLabel = text("0:00 / 0:00", 12f, muted)
        val seek = SeekBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser && vv.duration > 0) vv.seekTo(vv.duration * p / 100)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        controls.addView(playIcon)
        controls.addView(seek)
        controls.addView(timeLabel)
        box.addView(controls)

        vv.setOnPreparedListener { mp ->
            mp.isLooping = false
            vv.start(); playing = true; refreshIcon()
            val tick = object : Runnable {
                override fun run() {
                    if (screen != "preview") return
                    if (vv.duration > 0) {
                        seek.progress = vv.currentPosition * 100 / vv.duration
                        timeLabel.text = "${fmtTime(vv.currentPosition)} / ${fmtTime(vv.duration)}"
                    }
                    uiHandler.postDelayed(this, 500)
                }
            }
            uiHandler.post(tick)
        }
        vv.setOnCompletionListener { playing = false; refreshIcon() }
        vv.setOnErrorListener { _, _, _ ->
            toast("Video tidak bisa diputar di sini, coba buka dengan aplikasi lain")
            true
        }
        return box
    }

    private fun audioPlayer(path: String, f: DriveFile): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val icon = IconView(this, "music", kindColor(DriveFile.Kind.AUDIO), 72)
        icon.layoutParams = LinearLayout.LayoutParams(dp(72f), dp(72f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
        box.addView(icon)
        box.addView(spacer(8))
        box.addView(text(displayName(f), 14f, ink, true).apply { gravity = Gravity.CENTER })
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12f), 0, 0)
        }
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setDataSource(path)
            mp.prepare()
        } catch (e: Exception) {
            box.addView(text("Audio tidak bisa diputar di sini.", 13f, muted))
            return box
        }
        val playIcon = FrameLayout(this)
        fun refreshIcon() {
            playIcon.removeAllViews()
            playIcon.addView(IconView(this, if (mp.isPlaying) "pause" else "play", ink, 32))
        }
        refreshIcon()
        playIcon.isClickable = true
        playIcon.setOnClickListener {
            if (mp.isPlaying) mp.pause() else mp.start()
            refreshIcon()
        }
        val timeLabel = text("0:00 / ${fmtTime(mp.duration)}", 12f, muted)
        val seek = SeekBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser && mp.duration > 0) mp.seekTo(mp.duration * p / 100)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        controls.addView(playIcon); controls.addView(seek); controls.addView(timeLabel)
        box.addView(controls)
        mp.setOnCompletionListener { refreshIcon() }
        val tick = object : Runnable {
            override fun run() {
                if (screen != "preview") return
                if (mp.duration > 0) {
                    seek.progress = mp.currentPosition * 100 / mp.duration
                    timeLabel.text = "${fmtTime(mp.currentPosition)} / ${fmtTime(mp.duration)}"
                }
                uiHandler.postDelayed(this, 500)
            }
        }
        uiHandler.post(tick)
        return box
    }

    private fun pdfView(path: String): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        try {
            val fd = android.os.ParcelFileDescriptor.open(
                File(path), android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = android.graphics.pdf.PdfRenderer(fd)
            var pageIndex = 0
            val img = ImageView(this).apply {
                adjustViewBounds = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val label = text("", 13f, muted).apply { gravity = Gravity.CENTER }
            fun render() {
                val page = renderer.openPage(pageIndex)
                val bmp = Bitmap.createBitmap(
                    page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()
                img.setImageBitmap(bmp)
                label.text = "Halaman ${pageIndex + 1} dari ${renderer.pageCount}"
            }
            render()
            val nav = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            nav.addView(iconBtn("chevron-left", "Sebelumnya") {
                if (pageIndex > 0) { pageIndex--; render() }
            })
            nav.addView(label.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            nav.addView(iconBtn("chevron-right", "Berikutnya") {
                if (pageIndex < renderer.pageCount - 1) { pageIndex++; render() }
            })
            box.addView(img); box.addView(spacer(8)); box.addView(nav)
        } catch (e: Exception) {
            box.addView(text("PDF tidak bisa ditampilkan di sini.", 14f, muted))
        }
        return box
    }

    private fun openExternal(f: DriveFile) {
        val path = offlineEntry(f)?.optString("path") ?: f.localPath
        if (path == null || !File(path).exists()) {
            pendingPreview = null
            toast("Mengunduh dulu, lalu buka lagi dari menu file")
            startDownload(f, displayName(f))
            return
        }
        try {
            val shareDir = File(cacheDir, "share").apply { mkdirs() }
            val dest = File(shareDir, displayName(f).replace("/", "_"))
            File(path).copyTo(dest, overwrite = true)
            val uri = Uri.parse("content://id.faygo.faydrive.share/${Uri.encode(dest.name)}")
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, f.mime.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Buka dengan"))
        } catch (e: Exception) {
            toast("Tidak ada aplikasi untuk membuka file ini")
        }
    }

    // ---------- upload ----------
    private fun pickFiles() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, 42)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 42 || resultCode != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        data.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
        }
        data.data?.let { if (uris.isEmpty()) uris.add(it) }
        val folder = currentFolder ?: return
        uris.forEach { uri -> uploadOne(folder, uri) }
    }

    private fun uploadOne(folder: DriveFolder, uri: Uri) {
        Thread {
            try {
                var name = "file"
                var size = -1L
                contentResolver.query(uri, null, null, null, null)?.use { cur ->
                    if (cur.moveToFirst()) {
                        val ni = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val si = cur.getColumnIndex(OpenableColumns.SIZE)
                        if (ni >= 0) name = cur.getString(ni) ?: name
                        if (si >= 0 && !cur.isNull(si)) size = cur.getLong(si)
                    }
                }
                val mime = contentResolver.getType(uri) ?: "application/octet-stream"
                val premium = TdEngine.me?.isPremium == true
                val limit = if (premium) 4_000_000_000L else 2_000_000_000L
                if (size > limit) {
                    runOnUiThread {
                        toast("\"$name\" ${fmtSize(size)} melebihi batas Telegram ${fmtSize(limit)}${if (premium) " (Premium)" else ""}")
                    }
                    return@Thread
                }
                val dir = File(cacheDir, "upload").apply { mkdirs() }
                val dest = File(dir, name.replace("/", "_"))
                contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { input.copyTo(it) }
                } ?: throw Exception("file tidak bisa dibaca")
                runOnUiThread {
                    TdEngine.upload(folder.chatId, dest.absolutePath, name, mime, { msg ->
                        val sent = TdEngine.toDriveFile(msg)
                        if (sent != null) {
                            transfers[sent.fileId] = Transfer(name, 0, dest.length(), upload = true)
                            refreshBanner()
                        }
                    }, { err -> toast("Upload \"$name\" gagal: $err") })
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Gagal menyiapkan upload: ${e.message}") }
            }
        }.start()
    }

    // ---------- pengaturan ----------
    private fun switchRow(icon: String, title: String, sub: String, key: String, def: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glass(16f, 36)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
        }
        row.addView(IconView(this, icon, accent, 22))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(12f), 0, dp(8f), 0)
        }
        col.addView(text(title, 14f, ink, true))
        col.addView(text(sub, 12f, muted))
        row.addView(col)
        row.addView(Switch(this).apply {
            isChecked = prefs().getBoolean(key, def)
            setOnCheckedChangeListener { _, v ->
                prefs().edit().putBoolean(key, v).apply()
                if (v && screen == "folder") autoDownloadPass()
            }
        })
        return row
    }

    private fun sectionTitle(s: String): View = text(s, 16f, ink, true).apply {
        setPadding(0, dp(14f), 0, dp(8f))
    }

    private fun showSettings() {
        screen = "settings"
        val c = content ?: return
        c.removeAllViews()
        c.addView(header("Pengaturan", "FayDrive v1.2.2") { showHome() })
        c.addView(spacer(8))

        val me = TdEngine.me
        val account = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glass(20f, 42)
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
        }
        account.addView(text("Akun Telegram", 15f, ink, true))
        account.addView(text(
            listOfNotNull(me?.firstName, me?.lastName).joinToString(" ").ifBlank { "-" } +
            (me?.usernames?.editableUsername?.let { " (@$it)" } ?: "") +
            if (me?.isPremium == true) " • Premium (upload s.d. 4 GB)" else " • upload s.d. 2 GB",
            13f, muted))
        account.addView(text("Status koneksi: ${TdEngine.connectionText}", 13f, accent))
        account.addView(text("Jaringan sekarang: ${when (networkKind()) {
            "wifi" -> "Wi-Fi"; "cell" -> "Data seluler"; "none" -> "Tidak ada"; else -> "Lainnya"
        }}", 13f, muted))
        c.addView(account)

        c.addView(sectionTitle("Unduh otomatis — Wi-Fi"))
        c.addView(text("Saat memakai Wi-Fi, media berikut terunduh sendiri seperti di Telegram. Progresnya tetap tampil di bawah layar.", 12f, muted))
        c.addView(spacer(8))
        c.addView(switchRow("image", "Thumbnail", "Gambar kecil pratinjau foto & video", "auto_wifi_thumb", true))
        c.addView(switchRow("image", "Foto", "File foto ukuran penuh", "auto_wifi_photo", true))
        c.addView(switchRow("film", "Video", "File video ukuran penuh", "auto_wifi_video", false))
        c.addView(switchRow("file", "File / dokumen", "Dokumen, audio, dan arsip", "auto_wifi_file", false))

        c.addView(sectionTitle("Unduh otomatis — Data seluler"))
        c.addView(text("Hati-hati kuota: bawaan hanya thumbnail yang terunduh sendiri.", 12f, muted))
        c.addView(spacer(8))
        c.addView(switchRow("image", "Thumbnail", "Gambar kecil pratinjau foto & video", "auto_cell_thumb", true))
        c.addView(switchRow("image", "Foto", "File foto ukuran penuh", "auto_cell_photo", false))
        c.addView(switchRow("film", "Video", "File video ukuran penuh", "auto_cell_video", false))
        c.addView(switchRow("file", "File / dokumen", "Dokumen, audio, dan arsip", "auto_cell_file", false))

        c.addView(sectionTitle("Tampilan"))
        val themes = listOf("samudra" to "Samudra", "senja" to "Senja", "hutan" to "Hutan")
        val themeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        themes.forEachIndexed { i, (key, label) ->
            val active = prefs().getString("tema", "samudra") == key
            val chip = text(label, 13f, if (active) Color.WHITE else muted, active).apply {
                background = if (active) accentBtn() else glass(16f, 36)
                setPadding(dp(14f), dp(9f), dp(14f), dp(9f))
                gravity = Gravity.CENTER
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i > 0) leftMargin = dp(8f)
                }
                setOnClickListener {
                    prefs().edit().putString("tema", key).apply()
                    root?.background = bgDrawable()
                    showSettings()
                }
            }
            themeRow.addView(chip)
        }
        c.addView(text("Tema kaca (glassmorphism)", 13f, muted))
        c.addView(spacer(6))
        c.addView(themeRow)
        c.addView(spacer(10))
        c.addView(switchRow("grid", "Tampilan grid", "Daftar file tampil sebagai kotak thumbnail", "grid", false))

        c.addView(sectionTitle("Penyimpanan di HP"))
        val offArr = offlineList()
        var offSize = 0L
        for (i in 0 until offArr.length()) offSize += offArr.optJSONObject(i)?.optLong("size") ?: 0
        val cacheSize = dirSize(File(filesDir, "tdfiles")) + dirSize(cacheDir)
        c.addView(text("Offline di aplikasi: ${offArr.length()} file • ${fmtSize(offSize)}", 13f, muted))
        c.addView(text("Cache Telegram & sementara: ${fmtSize(cacheSize)}", 13f, muted))
        c.addView(spacer(8))
        c.addView(iconBtn("download", "Buka halaman Unduhan") { showDownloads() })
        c.addView(spacer(8))
        c.addView(iconBtn("trash", "Bersihkan cache") {
            Thread {
                cacheDir.deleteRecursively()
                File(filesDir, "tdfiles").listFiles()?.forEach { it.deleteRecursively() }
                runOnUiThread { toast("Cache dibersihkan. File offline dan di Telegram tetap aman."); showSettings() }
            }.start()
        })

        c.addView(sectionTitle("Akun & keamanan"))
        c.addView(iconBtn("key", "Ganti api_id / api_hash") { confirmResetCredentials() })
        c.addView(spacer(8))
        c.addView(iconBtn("log-out", "Keluar dari akun") {
            AlertDialog.Builder(this)
                .setTitle("Keluar?")
                .setMessage("Sesi Telegram di aplikasi ini ditutup. File di Telegram dan unduhan offline tetap ada.")
                .setPositiveButton("Keluar") { _, _ ->
                    TdEngine.logout { restartApp() }
                }
                .setNegativeButton("Batal", null)
                .show()
        })
        c.addView(spacer(8))
        c.addView(iconBtn("trash", "Hapus semua data lokal") {
            AlertDialog.Builder(this)
                .setTitle("Hapus data lokal?")
                .setMessage("Kunci API, sesi, cache, dan unduhan offline di HP ini dihapus. File di Telegram tidak terpengaruh.")
                .setPositiveButton("Hapus") { _, _ ->
                    TdEngine.logout {
                        Vault.remove(this, "api_id")
                        Vault.remove(this, "api_hash")
                        Vault.remove(this, "db_key")
                        File(filesDir, "tdlib").deleteRecursively()
                        File(filesDir, "tdfiles").deleteRecursively()
                        offlineDir().deleteRecursively()
                        offlineIndexFile().delete()
                        restartApp()
                    }
                }
                .setNegativeButton("Batal", null)
                .show()
        })

        c.addView(sectionTitle("Tentang FayDrive"))
        c.addView(text(
            "FayDrive menyimpan file di channel/grup privat akun Telegram kamu sendiri — tidak ada server FayDrive. " +
            "Batas upload mengikuti Telegram: 2 GB, atau 4 GB untuk Premium. " +
            "Aplikasi mandiri, tidak berafiliasi dengan Telegram. Cadangkan file penting juga di tempat lain.",
            13f, muted))
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when (screen) {
            "folder" -> showHome()
            "preview" -> { player?.release(); player = null; showFolder(); renderFilesOnly() }
            "downloads", "settings" -> showHome()
            "home" -> super.onBackPressed()
            else -> super.onBackPressed()
        }
    }
}
