package id.faygo.faydrive

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.drinkless.tdlib.TdApi
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : Activity() {

    // ---------- tema ----------
    private var dark = true
    private val bg get() = if (dark) Color.parseColor("#05070B") else Color.parseColor("#F2F7FC")
    private val surface get() = if (dark) Color.parseColor("#10151F") else Color.WHITE
    private val card get() = if (dark) Color.parseColor("#151C2A") else Color.WHITE
    private val textMain get() = if (dark) Color.WHITE else Color.parseColor("#0B1526")
    private val textMuted get() = if (dark) Color.parseColor("#93A4BC") else Color.parseColor("#5B6B82")
    private val accent get() = Color.parseColor("#2AABEE")
    private val accentDark get() = Color.parseColor("#1B7FB8")
    private val danger get() = Color.parseColor("#E5484D")

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private var root: FrameLayout? = null
    private var progressBar: ProgressBar? = null
    private var progressText: TextView? = null
    private var progressBox: LinearLayout? = null

    // status layar
    private var folders: List<DriveFolder> = emptyList()
    private var currentFolder: DriveFolder? = null
    private var files: List<DriveFile> = emptyList()
    private var category = "Semua"
    private var gridMode = false
    private var lastMessageId = 0L
    private var hasMore = false
    private var searchQuery = ""
    private var mediaPlayer: MediaPlayer? = null

    // transfer berjalan: fileId -> (label, ukuran total, untuk unduh simpan ke Downloads?)
    private data class Transfer(val label: String, val total: Long, val saveName: String?, val mime: String?)
    private val transfers = mutableMapOf<Int, Transfer>()
    private var pendingPreview: DriveFile? = null
    private var pendingExternal: DriveFile? = null

    companion object { private const val REQ_PICK = 42 }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = getSharedPreferences("faydrive_ui", MODE_PRIVATE).getBoolean("dark", true)
        root = FrameLayout(this)
        setContentView(root)
        TdEngine.onAuthState = { state -> onAuthState(state) }
        TdEngine.onConnection = { updateStatusPill() }
        TdEngine.onFileUpdate = { file -> onFileUpdate(file) }
        TdEngine.onSendSucceeded = {
            hideProgress(); toast("Upload selesai ✓"); currentFolder?.let { loadFiles(it, reset = true) }
        }
        TdEngine.onSendFailed = { _, msg -> hideProgress(); toast("Upload gagal: $msg") }
        TdEngine.onNewMessage = { msg ->
            val f = currentFolder
            if (f != null && msg.chatId == f.chatId && TdEngine.toDriveFile(msg) != null) {
                loadFiles(f, reset = true)
            }
        }
        TdEngine.start(this)
        showLoading("Menyiapkan FayDrive…")
        // Parameter dipasang saat TDLib meminta (AuthorizationStateWaitTdlibParameters).
    }

    override fun onDestroy() {
        mediaPlayer?.release(); mediaPlayer = null
        super.onDestroy()
    }

    // ---------- kerangka layar ----------
    private fun setScreen(content: View) {
        root?.removeAllViews()
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        wrap.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        // kotak progres transfer (muncul saat upload/download)
        progressBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(12))
            background = rounded(surface, 0)
            visibility = View.GONE
        }
        progressText = label("", 13, textMain).apply { setPadding(0, 0, 0, dp(6)) }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0
        }
        progressBox!!.addView(progressText)
        progressBox!!.addView(progressBar, LinearLayout.LayoutParams(-1, dp(8)))
        wrap.addView(progressBox, LinearLayout.LayoutParams(-1, -2))
        root?.addView(wrap, FrameLayout.LayoutParams(-1, -1))
        if (transfers.isNotEmpty()) progressBox?.visibility = View.VISIBLE
    }

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = dp(radiusDp).toFloat() }

    private fun label(text: String, sizeSp: Int, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text; textSize = sizeSp.toFloat(); setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(0f, 1.15f)
        }

    private fun primaryButton(text: String, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text; textSize = 16f; setTextColor(Color.WHITE)
            background = rounded(accent, 16); isAllCaps = false
            minimumHeight = dp(52)
            setOnClickListener { onClick() }
        }

    private fun ghostButton(text: String, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text; textSize = 15f; setTextColor(accent)
            background = rounded(card, 16); isAllCaps = false
            minimumHeight = dp(48)
            setOnClickListener { onClick() }
        }

    private fun input(hint: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText =
        EditText(this).apply {
            this.hint = hint; textSize = 16f; setTextColor(textMain)
            setHintTextColor(textMuted); inputType = type
            background = rounded(card, 14)
            setPadding(dp(16), dp(14), dp(16), dp(14)); minimumHeight = dp(52)
        }

    private fun scrollColumn(): Pair<ScrollView, LinearLayout> {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        val sv = ScrollView(this).apply { addView(col, ViewGroup.LayoutParams(-1, -2)) }
        return sv to col
    }

    private fun space(h: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(-1, dp(h))
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun showLoading(msg: String) {
        val (sv, col) = scrollColumn()
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.addView(space(120))
        col.addView(label("☁️", 54, accent).apply { gravity = Gravity.CENTER })
        col.addView(label("FayDrive", 34, textMain, bold = true).apply { gravity = Gravity.CENTER })
        col.addView(label("Telegram kamu, cloud kamu.", 15, textMuted).apply { gravity = Gravity.CENTER })
        col.addView(space(28))
        col.addView(ProgressBar(this))
        col.addView(space(14))
        col.addView(label(msg, 14, textMuted).apply { gravity = Gravity.CENTER })
        setScreen(sv)
    }

    // ---------- alur login ----------
    private fun onAuthState(state: TdApi.AuthorizationState) {
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                val apiId = Vault.get(this, "api_id")?.toIntOrNull()
                val apiHash = Vault.get(this, "api_hash")
                if (apiId != null && !apiHash.isNullOrBlank()) {
                    TdEngine.setParameters(this, apiId, apiHash) { showApiKeyScreen(it) }
                } else showApiKeyScreen(null)
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                if (Vault.get(this, "api_id") == null) showApiKeyScreen(null) else showPhoneScreen()
            }
            is TdApi.AuthorizationStateWaitCode -> showCodeScreen()
            is TdApi.AuthorizationStateWaitPassword -> showPasswordScreen(state.passwordHint)
            is TdApi.AuthorizationStateWaitRegistration -> showRegisterScreen()
            is TdApi.AuthorizationStateReady -> showHome()
            is TdApi.AuthorizationStateLoggingOut -> showLoading("Keluar…")
            is TdApi.AuthorizationStateClosing -> showLoading("Menutup…")
            is TdApi.AuthorizationStateClosed -> showLoading("Sesi ditutup. Buka lagi aplikasinya ya.")
            else -> showLoading("Menyiapkan…")
        }
    }

    private fun loginHeader(col: LinearLayout, title: String, sub: String) {
        col.addView(space(36))
        col.addView(label("☁️", 46, accent))
        col.addView(space(10))
        col.addView(label(title, 30, textMain, bold = true))
        col.addView(space(6))
        col.addView(label(sub, 15, textMuted))
        col.addView(space(26))
    }

    private fun showApiKeyScreen(error: String?) {
        val (sv, col) = scrollColumn()
        loginHeader(col, "FayDrive",
            "Simpan file di channel Telegram kamu sendiri. Tanpa server lain, tanpa biaya.")
        col.addView(label("Langkah 1 dari 3 — Kunci aplikasi Telegram kamu", 16, textMain, bold = true))
        col.addView(space(8))
        col.addView(label(
            "FayDrive butuh api_id dan api_hash milikmu sendiri (gratis, sekali buat):\n" +
            "1. Buka my.telegram.org, login nomor HP kamu\n" +
            "2. Pilih \"API development tools\"\n" +
            "3. Isi nama aplikasi bebas, misalnya FayDrive\n" +
            "4. Salin api_id dan api_hash ke sini\n\n" +
            "Kunci ini disimpan terenkripsi di HP ini saja, tidak dikirim ke mana-mana selain ke Telegram.",
            14, textMuted))
        col.addView(space(16))
        val idInput = input("api_id (angka)", InputType.TYPE_CLASS_NUMBER)
        val hashInput = input("api_hash (huruf & angka panjang)")
        Vault.get(this, "api_id")?.let { idInput.setText(it) }
        col.addView(idInput); col.addView(space(12)); col.addView(hashInput)
        if (error != null) {
            col.addView(space(12))
            col.addView(label("⚠ $error", 14, danger))
        }
        col.addView(space(20))
        col.addView(primaryButton("Lanjut") {
            val id = idInput.text.toString().trim().filter { it.isDigit() }.toIntOrNull()
            val hash = hashInput.text.toString().trim().replace(" ", "").replace("\n", "").lowercase()
            if (id == null) { toast("api_id harus angka ya, contoh 12345678."); return@primaryButton }
            if (!hash.matches(Regex("[0-9a-f]{32}"))) {
                toast("api_hash harus 32 karakter huruf kecil+angka. Yang kamu masukkan ${hash.length} karakter — cek lagi copy-nya dari my.telegram.org ya.")
                return@primaryButton
            }
            Vault.put(this, "api_id", id.toString())
            Vault.put(this, "api_hash", hash)
            showLoading("Menghubungkan ke Telegram…")
            TdEngine.setParameters(this, id, hash) { err -> showApiKeyScreen(err) }
        })
        col.addView(space(12))
        col.addView(ghostButton("Buka my.telegram.org") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org")))
        })
        setScreen(sv)
    }

    private fun showPhoneScreen() {
        val (sv, col) = scrollColumn()
        loginHeader(col, "Masuk dengan Telegram", "Langkah 2 dari 3 — nomor HP akun Telegram kamu.")
        val phone = input("Nomor HP, contoh +6281234567890", InputType.TYPE_CLASS_PHONE)
        getSharedPreferences("faydrive_ui", MODE_PRIVATE).getString("phone", null)?.let { phone.setText(it) }
        col.addView(phone)
        col.addView(space(20))
        col.addView(primaryButton("Kirim kode verifikasi") {
            var num = phone.text.toString().trim().replace(" ", "").replace("-", "")
            if (num.startsWith("0")) num = "+62" + num.drop(1)
            if (!num.startsWith("+") || num.length < 9) { toast("Nomornya pakai format +62… ya."); return@primaryButton }
            getSharedPreferences("faydrive_ui", MODE_PRIVATE).edit().putString("phone", num).apply()
            showLoading("Mengirim kode ke Telegram kamu…")
            TdEngine.send(TdApi.SetAuthenticationPhoneNumber(num, null), { },
                { err ->
                    if (err.contains("api_id")) showApiKeyScreen(err) else { showPhoneScreen(); toast(err) }
                })
        })
        col.addView(space(16))
        col.addView(label("Kode dikirim ke aplikasi Telegram kamu (bukan SMS, kecuali belum punya Telegram). " +
            "Jangan berikan kode itu ke siapa pun, termasuk ke aku.", 13, textMuted))
        col.addView(space(20))
        col.addView(ghostButton("🔑  Ganti api_id / api_hash") { resetCredentials() })
        setScreen(sv)
    }

    /** Keluar, hapus kunci + database lokal, kembali ke layar kunci. */
    private fun resetCredentials() {
        showLoading("Membersihkan data login…")
        TdEngine.logout {
            Vault.remove(this, "api_id"); Vault.remove(this, "api_hash"); Vault.remove(this, "db_key")
            thread {
                File(filesDir, "tdlib").deleteRecursively()
                File(filesDir, "tdfiles").deleteRecursively()
                runOnUiThread {
                    val intent = packageManager.getLaunchIntentForPackage(packageName)
                    intent?.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                    finishAffinity()
                    Runtime.getRuntime().exit(0)
                }
            }
        }
    }

    private fun showCodeScreen() {
        val (sv, col) = scrollColumn()
        loginHeader(col, "Kode verifikasi", "Langkah 3 dari 3 — masukkan kode yang masuk ke Telegram kamu.")
        val code = input("Kode verifikasi", InputType.TYPE_CLASS_NUMBER)
        col.addView(code)
        col.addView(space(20))
        col.addView(primaryButton("Verifikasi") {
            val c = code.text.toString().trim()
            if (c.isEmpty()) { toast("Kodenya belum diisi."); return@primaryButton }
            showLoading("Memeriksa kode…")
            TdEngine.send(TdApi.CheckAuthenticationCode(c), { },
                { err -> showCodeScreen(); toast(err) })
        })
        setScreen(sv)
    }

    private fun showPasswordScreen(hint: String?) {
        val (sv, col) = scrollColumn()
        loginHeader(col, "Verifikasi dua langkah",
            "Akun kamu pakai password tambahan." + if (!hint.isNullOrBlank()) " Petunjuk: $hint" else "")
        val pass = input("Password verifikasi dua langkah",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        col.addView(pass)
        col.addView(space(20))
        col.addView(primaryButton("Masuk") {
            showLoading("Memeriksa password…")
            TdEngine.send(TdApi.CheckAuthenticationPassword(pass.text.toString()), { },
                { err -> showPasswordScreen(hint); toast(err) })
        })
        setScreen(sv)
    }

    private fun showRegisterScreen() {
        val (sv, col) = scrollColumn()
        loginHeader(col, "Buat akun Telegram", "Nomor ini belum punya akun Telegram. Isi nama kamu.")
        val first = input("Nama depan")
        val last = input("Nama belakang (boleh kosong)")
        col.addView(first); col.addView(space(12)); col.addView(last)
        col.addView(space(20))
        col.addView(primaryButton("Daftar & masuk") {
            if (first.text.isBlank()) { toast("Nama depan wajib diisi."); return@primaryButton }
            TdEngine.send(TdApi.RegisterUser(first.text.toString().trim(), last.text.toString().trim(), false),
                { }, { err -> toast(err) })
        })
        setScreen(sv)
    }

    // ---------- beranda / folder ----------
    private var statusPill: TextView? = null
    private fun updateStatusPill() { statusPill?.text = "● ${TdEngine.connectionText}" }

    private fun headerBar(title: String, subtitle: String, back: (() -> Unit)? = null): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(10))
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (back != null) {
            row.addView(label("‹", 34, accent).apply {
                setPadding(0, 0, dp(14), 0); minimumWidth = dp(44); minimumHeight = dp(44); gravity = Gravity.CENTER
                setOnClickListener { back() }
            })
        }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(label(title, 27, textMain, bold = true))
        titles.addView(label(subtitle, 13, textMuted))
        row.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        statusPill = label("● ${TdEngine.connectionText}", 12, accent).apply {
            background = rounded(card, 20); setPadding(dp(12), dp(7), dp(12), dp(7))
        }
        row.addView(statusPill)
        bar.addView(row)
        return bar
    }

    private fun showHome() {
        currentFolder = null
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val meName = TdEngine.me?.let { "${it.firstName} ${it.lastName}".trim() } ?: ""
        wrap.addView(headerBar("FayDrive", if (meName.isBlank()) "Telegram kamu, cloud kamu." else "Halo, $meName 👋"))
        val (sv, col) = scrollColumn()
        col.setPadding(dp(20), dp(6), dp(20), dp(20))

        // kartu hero
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#123A5C"), Color.parseColor("#1B7FB8"), accent)
            ).apply { cornerRadius = dp(22).toFloat() }
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        hero.addView(label("Penyimpanan tanpa batas*", 21, Color.WHITE, bold = true))
        hero.addView(space(6))
        hero.addView(label("File tersimpan di channel privat & Pesan Tersimpan akun Telegram kamu sendiri. " +
            "Folder di bawah ini adalah channel & grup privat tempat kamu jadi admin.", 14, Color.parseColor("#D9F1FF")))
        hero.addView(space(8))
        hero.addView(label("*Per file maks 2 GB (4 GB kalau Telegram Premium), sesuai aturan Telegram.",
            12, Color.parseColor("#BFE6FA")))
        col.addView(hero)
        col.addView(space(22))
        col.addView(label("Folder saya", 19, textMain, bold = true))
        col.addView(space(12))

        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listBox.addView(label("Memuat folder dari Telegram…", 14, textMuted))
        col.addView(listBox)
        col.addView(space(18))
        col.addView(primaryButton("＋  Buat folder baru") { showCreateFolderDialog() })
        col.addView(space(12))
        col.addView(ghostButton("⚙  Pengaturan") { showSettings() })
        wrap.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        setScreen(wrap)

        TdEngine.loadFolders({ result ->
            folders = result
            listBox.removeAllViews()
            if (result.isEmpty()) {
                listBox.addView(label("Belum ada folder. Buat folder baru di bawah ini ya.", 14, textMuted))
            }
            for (folder in result) listBox.addView(folderCard(folder))
        }, { err ->
            listBox.removeAllViews()
            listBox.addView(label("Gagal memuat folder: $err", 14, danger))
            listBox.addView(space(10))
            listBox.addView(ghostButton("Coba lagi") { showHome() })
        })
    }

    private fun folderCard(folder: DriveFolder): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(card, 18)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
            minimumHeight = dp(72)
            setOnClickListener { openFolder(folder) }
        }
        row.addView(label(if (folder.isSaved) "🔖" else "📁", 30, accent).apply {
            background = rounded(surface, 14); setPadding(dp(12), dp(10), dp(12), dp(10)); gravity = Gravity.CENTER
        })
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0)
        }
        texts.addView(label(folder.title, 17, textMain, bold = true))
        texts.addView(label(
            when {
                folder.isSaved -> "Pesan Tersimpan • pribadi"
                folder.isGroup -> "Grup privat • ${folder.memberCount} anggota"
                else -> "Channel privat • ${folder.memberCount} anggota"
            },
            13, textMuted))
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(label("›", 26, textMuted))
        return row
    }

    private fun showCreateFolderDialog() {
        val nameInput = input("Nama folder, contoh: Dokumen Penting")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0)
            addView(label("Folder baru dibuat sebagai channel privat Telegram. " +
                "Hanya kamu yang bisa melihat isinya, kecuali kamu mengundang orang lain lewat aplikasi Telegram.", 14, textMuted))
            addView(space(14)); addView(nameInput)
        }
        AlertDialog.Builder(this)
            .setTitle("Buat folder baru")
            .setView(box)
            .setPositiveButton("Buat") { _, _ ->
                val name = nameInput.text.toString().trim()
                if (name.isEmpty()) { toast("Nama folder belum diisi."); return@setPositiveButton }
                toast("Membuat folder…")
                TdEngine.createFolder(name, { folder ->
                    toast("Folder \"${folder.title}\" jadi ✓")
                    openFolder(folder)
                }, { err -> toast("Gagal membuat folder: $err") })
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---------- isi folder ----------
    private fun openFolder(folder: DriveFolder) {
        currentFolder = folder
        category = "Semua"; searchQuery = ""; files = emptyList()
        showFiles(loading = true)
        loadFiles(folder, reset = true)
    }

    private fun loadFiles(folder: DriveFolder, reset: Boolean) {
        if (searchQuery.isNotBlank()) {
            TdEngine.searchFiles(folder.chatId, searchQuery, { result ->
                if (currentFolder?.chatId != folder.chatId) return@searchFiles
                files = result; hasMore = false; showFiles(loading = false)
            }, { err -> toast("Pencarian gagal: $err"); showFiles(loading = false) })
            return
        }
        val from = if (reset) 0L else lastMessageId
        TdEngine.loadFiles(folder.chatId, from, 100, { result, lastId, more ->
            if (currentFolder?.chatId != folder.chatId) return@loadFiles
            files = if (reset) result else (files + result).distinctBy { it.messageId }
            lastMessageId = lastId; hasMore = more
            showFiles(loading = false)
        }, { err -> toast("Gagal memuat file: $err"); showFiles(loading = false) })
    }

    private fun filteredFiles(): List<DriveFile> = when (category) {
        "Dokumen" -> files.filter { it.kind == DriveFile.Kind.DOCUMENT }
        "Foto" -> files.filter { it.kind == DriveFile.Kind.PHOTO }
        "Video" -> files.filter { it.kind == DriveFile.Kind.VIDEO }
        "Audio" -> files.filter { it.kind == DriveFile.Kind.AUDIO }
        "Arsip" -> files.filter { it.kind == DriveFile.Kind.ARCHIVE }
        else -> files
    }

    private fun showFiles(loading: Boolean) {
        val folder = currentFolder ?: return showHome()
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(headerBar(folder.title,
            when { folder.isSaved -> "Pesan Tersimpan"; folder.isGroup -> "Grup privat"; else -> "Channel privat" }) { showHome() })

        // pencarian + toggle tampilan
        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(2), dp(20), dp(8))
        }
        val search = input("🔍 Cari file di folder ini…").apply {
            setText(searchQuery); setSelection(searchQuery.length)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, _, _ ->
                searchQuery = text.toString().trim()
                showFiles(loading = true); loadFiles(folder, reset = true); true
            }
        }
        tools.addView(search, LinearLayout.LayoutParams(0, -2, 1f))
        tools.addView(label(if (gridMode) "☰" else "▦", 24, accent).apply {
            setPadding(dp(14), dp(10), dp(4), dp(10)); minimumWidth = dp(48); minimumHeight = dp(48); gravity = Gravity.CENTER
            setOnClickListener { gridMode = !gridMode; showFiles(loading = false) }
        })
        wrap.addView(tools)

        // chip kategori
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(20), 0, dp(20), dp(10)) }
        for (cat in listOf("Semua", "Dokumen", "Foto", "Video", "Audio", "Arsip")) {
            val selected = cat == category
            chipRow.addView(label(cat, 13, if (selected) Color.WHITE else textMuted, bold = selected).apply {
                background = rounded(if (selected) accent else card, 20)
                setPadding(dp(14), dp(9), dp(14), dp(9)); minimumHeight = dp(44); gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) }
                setOnClickListener { category = cat; showFiles(loading = false) }
            })
        }
        wrap.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(chipRow)
        })

        val (sv, col) = scrollColumn()
        col.setPadding(dp(20), dp(4), dp(20), dp(20))
        val shown = filteredFiles()
        when {
            loading -> col.addView(label("Memuat file dari Telegram…", 14, textMuted))
            shown.isEmpty() -> {
                col.addView(space(40))
                col.addView(label("🗂️", 44, accent).apply { gravity = Gravity.CENTER })
                col.addView(label(
                    if (searchQuery.isNotBlank()) "Tidak ada file cocok dengan \"$searchQuery\"."
                    else if (category != "Semua") "Belum ada file kategori $category di folder ini."
                    else "Folder ini masih kosong.\nUpload file pertamamu lewat tombol di bawah.",
                    15, textMuted).apply { gravity = Gravity.CENTER })
            }
            gridMode -> {
                var row: LinearLayout? = null
                shown.forEachIndexed { i, file ->
                    if (i % 2 == 0) {
                        row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                        col.addView(row)
                    }
                    row!!.addView(fileGridCard(file),
                        LinearLayout.LayoutParams(0, -2, 1f).apply {
                            if (i % 2 == 0) rightMargin = dp(10); bottomMargin = dp(12)
                        })
                }
                if (shown.size % 2 == 1) row!!.addView(View(this), LinearLayout.LayoutParams(0, -2, 1f))
            }
            else -> for (file in shown) col.addView(fileRow(file))
        }
        if (hasMore && searchQuery.isBlank()) {
            col.addView(space(8))
            col.addView(ghostButton("Muat file lebih lama") { loadFiles(folder, reset = false) })
        }
        wrap.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))

        val bottom = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), dp(18)) }
        bottom.addView(primaryButton("⬆  Upload file ke folder ini") { pickFile() },
            LinearLayout.LayoutParams(-1, -2))
        wrap.addView(bottom)
        setScreen(wrap)
    }

    private fun kindIcon(file: DriveFile): String = when (file.kind) {
        DriveFile.Kind.PHOTO -> "🖼️"
        DriveFile.Kind.VIDEO -> "🎬"
        DriveFile.Kind.AUDIO -> "🎵"
        DriveFile.Kind.ARCHIVE -> "🗜️"
        DriveFile.Kind.DOCUMENT -> if (file.mime == "application/pdf" ||
            file.name.endsWith(".pdf", true)) "📕" else "📄"
    }

    private fun fileRow(file: DriveFile): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(card, 16)
            setPadding(dp(14), dp(12), dp(8), dp(12))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
            minimumHeight = dp(68)
            setOnClickListener { preview(file) }
        }
        row.addView(label(kindIcon(file), 26, accent).apply {
            background = rounded(surface, 12); setPadding(dp(10), dp(8), dp(10), dp(8)); gravity = Gravity.CENTER
        })
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(6), 0)
        }
        texts.addView(label(file.name, 15, textMain, bold = true).apply {
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        texts.addView(label("${formatSize(file.size)} • ${formatDate(file.date)}", 12, textMuted))
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(label("⋮", 24, textMuted).apply {
            setPadding(dp(12), dp(10), dp(12), dp(10)); minimumWidth = dp(48); minimumHeight = dp(48); gravity = Gravity.CENTER
            setOnClickListener { showFileMenu(file) }
        })
        return row
    }

    private fun fileGridCard(file: DriveFile): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(card, 16)
            setPadding(dp(14), dp(16), dp(14), dp(14))
            minimumHeight = dp(132)
            setOnClickListener { preview(file) }
            setOnLongClickListener { showFileMenu(file); true }
        }
        box.addView(label(kindIcon(file), 36, accent))
        box.addView(space(10))
        box.addView(label(file.name, 14, textMain, bold = true).apply {
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        box.addView(label(formatSize(file.size), 12, textMuted))
        return box
    }

    private fun showFileMenu(file: DriveFile) {
        val options = arrayOf("👁  Lihat / putar", "⬇  Unduh ke HP", "↗  Buka dengan aplikasi lain", "🗑  Hapus dari folder")
        AlertDialog.Builder(this)
            .setTitle(file.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> preview(file)
                    1 -> downloadToDevice(file)
                    2 -> openExternal(file)
                    3 -> confirmDelete(file)
                }
            }
            .show()
    }

    private fun confirmDelete(file: DriveFile) {
        AlertDialog.Builder(this)
            .setTitle("Hapus file ini?")
            .setMessage("\"${file.name}\" akan dihapus dari Telegram untuk semua orang. Tidak bisa dibatalkan.")
            .setPositiveButton("Hapus") { _, _ ->
                TdEngine.deleteFile(file, {
                    files = files.filter { it.messageId != file.messageId }
                    toast("File dihapus ✓"); showFiles(loading = false)
                }, { err -> toast("Gagal menghapus: $err") })
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---------- upload ----------
    private fun pickFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(intent, REQ_PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) return
        val folder = currentFolder ?: return
        val uris = mutableListOf<Uri>()
        data.clipData?.let { clip -> for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri) }
        if (uris.isEmpty()) data.data?.let { uris.add(it) }
        for (uri in uris) uploadUri(folder, uri)
    }

    private fun uploadUri(folder: DriveFolder, uri: Uri) {
        showProgress("Menyiapkan upload…", 0)
        thread {
            try {
                var name = "file"
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) name = c.getString(0) ?: name
                }
                val mime = contentResolver.getType(uri) ?: "application/octet-stream"
                val dir = File(cacheDir, "upload").apply { mkdirs() }
                val dest = File(dir, File(name).name)
                contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { input.copyTo(it) }
                } ?: throw IllegalStateException("File tidak bisa dibaca")
                val limitGb = if (TdEngine.me?.isPremium == true) 4L else 2L
                if (dest.length() > limitGb * 1024 * 1024 * 1024) {
                    runOnUiThread {
                        hideProgress()
                        toast("\"$name\" lebih dari $limitGb GB, melebihi batas Telegram per file.")
                    }
                    dest.delete(); return@thread
                }
                runOnUiThread {
                    showProgress("Mengupload $name…", 0)
                    TdEngine.upload(folder.chatId, dest.absolutePath, name, mime, { msg ->
                        val sent = TdEngine.toDriveFile(msg)
                        if (sent != null) {
                            transfers[sent.fileId] = Transfer("Mengupload $name", dest.length(), null, null)
                        }
                    }, { err -> hideProgress(); toast("Upload gagal: $err") })
                }
            } catch (e: Exception) {
                runOnUiThread { hideProgress(); toast("Upload gagal: ${e.message}") }
            }
        }
    }

    // ---------- download & progres ----------
    private fun downloadToDevice(file: DriveFile) {
        if (file.localPath != null && File(file.localPath).exists()) {
            saveToDownloads(File(file.localPath), file.name, file.mime)
            return
        }
        transfers[file.fileId] = Transfer("Mengunduh ${file.name}", file.size, file.name, file.mime)
        showProgress("Mengunduh ${file.name}…", 0)
        TdEngine.download(file.fileId, { f ->
            if (f.local.isDownloadingCompleted && f.local.path.isNotBlank()) {
                transfers.remove(file.fileId); hideProgress()
                saveToDownloads(File(f.local.path), file.name, file.mime)
            }
        }, { err ->
            transfers.remove(file.fileId); hideProgress(); toast("Unduh gagal: $err")
        })
    }

    private fun onFileUpdate(file: TdApi.File) {
        val transfer = transfers[file.id] ?: return
        val total = if (file.size > 0) file.size else transfer.total
        val doneBytes = maxOf(file.local.downloadedSize, file.remote.uploadedSize)
        val pct = if (total > 0) ((doneBytes * 100) / total).toInt().coerceIn(0, 100) else 0
        val uploading = file.remote.isUploadingActive
        showProgress(
            "${transfer.label} — $pct% (${formatSize(doneBytes)} / ${formatSize(total)})", pct)

        val downloadDone = file.local.isDownloadingCompleted && file.local.path.isNotBlank()
        if (downloadDone && transfer.saveName != null) {
            transfers.remove(file.id)
            if (transfers.isEmpty()) hideProgress()
            saveToDownloads(File(file.local.path), transfer.saveName, transfer.mime ?: "application/octet-stream")
        } else if (downloadDone && pendingExternal?.fileId == file.id) {
            transfers.remove(file.id)
            if (transfers.isEmpty()) hideProgress()
            val pf = pendingExternal; pendingExternal = null
            if (pf != null) openExternal(pf.copy(localPath = file.local.path))
        } else if (downloadDone && pendingPreview?.fileId == file.id) {
            transfers.remove(file.id)
            if (transfers.isEmpty()) hideProgress()
            val pf = pendingPreview; pendingPreview = null
            if (pf != null) showPreview(pf.copy(localPath = file.local.path))
        } else if (!uploading && file.remote.isUploadingCompleted) {
            transfers.remove(file.id)
        }
    }

    private fun saveToDownloads(src: File, name: String, mime: String) {
        thread {
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name)
                        put(MediaStore.Downloads.MIME_TYPE, mime.ifBlank { "application/octet-stream" })
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/FayDrive")
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("MediaStore menolak")
                    contentResolver.openOutputStream(uri)?.use { out ->
                        src.inputStream().use { it.copyTo(out) }
                    }
                } else {
                    val dir = File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "FayDrive").apply { mkdirs() }
                    src.copyTo(File(dir, File(name).name), overwrite = true)
                }
                runOnUiThread { toast("Tersimpan di Download/FayDrive/$name ✓") }
            } catch (e: Exception) {
                runOnUiThread { toast("Gagal menyimpan: ${e.message}") }
            }
        }
    }

    private fun showProgress(text: String, pct: Int) {
        progressBox?.visibility = View.VISIBLE
        progressText?.text = text
        progressBar?.progress = pct
    }

    private fun hideProgress() {
        if (transfers.isEmpty()) progressBox?.visibility = View.GONE
    }

    // ---------- preview ----------
    private fun preview(file: DriveFile) {
        if (file.localPath != null && File(file.localPath).exists()) { showPreview(file); return }
        pendingPreview = file
        transfers[file.fileId] = Transfer("Menyiapkan ${file.name}", file.size, null, null)
        showProgress("Menyiapkan ${file.name}…", 0)
        TdEngine.download(file.fileId, { f ->
            if (f.local.isDownloadingCompleted && f.local.path.isNotBlank()) {
                transfers.remove(file.fileId); hideProgress(); pendingPreview = null
                showPreview(file.copy(localPath = f.local.path))
            }
        }, { err ->
            transfers.remove(file.fileId); hideProgress(); pendingPreview = null
            toast("Gagal menyiapkan file: $err")
        })
    }

    private fun showPreview(file: DriveFile) {
        mediaPlayer?.release(); mediaPlayer = null
        val path = file.localPath ?: return
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(headerBar(file.name, "${formatSize(file.size)} • ${formatDate(file.date)}") {
            mediaPlayer?.release(); mediaPlayer = null; showFiles(loading = false)
        })
        val (sv, col) = scrollColumn()
        col.setPadding(dp(20), dp(6), dp(20), dp(20))
        val ext = file.name.substringAfterLast('.', "").lowercase()
        when {
            file.kind == DriveFile.Kind.PHOTO || file.mime.startsWith("image/") -> {
                val bmp = decodeSampled(path, 1600)
                if (bmp != null) {
                    col.addView(ImageView(this).apply {
                        setImageBitmap(bmp); adjustViewBounds = true
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        background = rounded(card, 16)
                    }, LinearLayout.LayoutParams(-1, -2))
                } else col.addView(label("Gambar tidak bisa ditampilkan.", 14, textMuted))
            }
            file.kind == DriveFile.Kind.VIDEO || file.mime.startsWith("video/") -> {
                val video = VideoView(this).apply {
                    setVideoPath(path)
                    setMediaController(MediaController(this@MainActivity).also { it.setAnchorView(this) })
                    setOnPreparedListener { it.start() }
                    setOnErrorListener { _, _, _ ->
                        toast("Video ini tidak bisa diputar di aplikasi, coba buka dengan aplikasi lain."); true
                    }
                }
                col.addView(video, LinearLayout.LayoutParams(-1, dp(420)))
                col.addView(space(10))
                col.addView(label("Ketuk video untuk tombol putar/jeda.", 12, textMuted))
            }
            file.kind == DriveFile.Kind.AUDIO || file.mime.startsWith("audio/") -> {
                col.addView(label("🎵", 64, accent).apply { gravity = Gravity.CENTER })
                col.addView(space(16))
                val status = label("Siap diputar", 14, textMuted).apply { gravity = Gravity.CENTER }
                col.addView(status); col.addView(space(16))
                val playBtn = primaryButton("▶  Putar") { }
                playBtn.setOnClickListener {
                    val mp = mediaPlayer
                    if (mp == null) {
                        mediaPlayer = MediaPlayer().apply {
                            setDataSource(path); prepare(); start()
                            setOnCompletionListener { status.text = "Selesai"; playBtn.text = "▶  Putar lagi" }
                        }
                        status.text = "Memutar…"; playBtn.text = "⏸  Jeda"
                    } else if (mp.isPlaying) {
                        mp.pause(); status.text = "Jeda"; playBtn.text = "▶  Lanjut"
                    } else {
                        mp.start(); status.text = "Memutar…"; playBtn.text = "⏸  Jeda"
                    }
                }
                col.addView(playBtn)
            }
            ext == "pdf" || file.mime == "application/pdf" -> showPdf(col, path)
            ext in setOf("txt", "md", "json", "csv", "log") || file.mime.startsWith("text/") -> {
                val text = try {
                    File(path).inputStream().use { String(it.readNBytes(64 * 1024), Charsets.UTF_8) }
                } catch (e: Exception) { "(tidak bisa dibaca)" }
                col.addView(label(text, 13, textMain).apply {
                    background = rounded(card, 14); setPadding(dp(16), dp(16), dp(16), dp(16))
                    typeface = Typeface.MONOSPACE
                })
            }
            else -> {
                col.addView(space(30))
                col.addView(label(kindIcon(file), 56, accent).apply { gravity = Gravity.CENTER })
                col.addView(space(12))
                col.addView(label("File jenis ini dibuka dengan aplikasi lain di HP kamu.", 15, textMuted)
                    .apply { gravity = Gravity.CENTER })
            }
        }
        col.addView(space(22))
        col.addView(primaryButton("⬇  Unduh ke HP") { downloadToDevice(file) })
        col.addView(space(12))
        col.addView(ghostButton("↗  Buka dengan aplikasi lain") { openExternal(file) })
        col.addView(space(12))
        col.addView(ghostButton("🗑  Hapus dari folder") { confirmDelete(file) })
        wrap.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        setScreen(wrap)
    }

    private fun showPdf(col: LinearLayout, path: String) {
        try {
            val fd = android.os.ParcelFileDescriptor.open(File(path),
                android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = android.graphics.pdf.PdfRenderer(fd)
            var pageIndex = 0
            val image = ImageView(this).apply {
                adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER
                background = rounded(Color.WHITE, 12)
            }
            val pageLabel = label("", 13, textMuted).apply { gravity = Gravity.CENTER }
            fun render() {
                val page = renderer.openPage(pageIndex)
                val w = 1080
                val h = (w.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()
                image.setImageBitmap(bmp)
                pageLabel.text = "Halaman ${pageIndex + 1} dari ${renderer.pageCount}"
            }
            col.addView(image, LinearLayout.LayoutParams(-1, -2))
            col.addView(space(12))
            col.addView(pageLabel)
            col.addView(space(10))
            val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            nav.addView(ghostButton("‹ Sebelumnya") {
                if (pageIndex > 0) { pageIndex--; render() }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(10) })
            nav.addView(ghostButton("Berikutnya ›") {
                if (pageIndex < renderer.pageCount - 1) { pageIndex++; render() }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            col.addView(nav)
            render()
        } catch (e: Exception) {
            col.addView(label("PDF tidak bisa dibuka di aplikasi (${e.message}). Coba aplikasi lain.", 14, textMuted))
        }
    }

    private fun decodeSampled(path: String, maxDim: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        var sample = 1
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) sample *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun openExternal(file: DriveFile) {
        if (file.localPath == null || !File(file.localPath).exists()) {
            toast("Menyiapkan file dulu…")
            pendingPreview = null
            transfers[file.fileId] = Transfer("Menyiapkan ${file.name}", file.size, null, null)
            showProgress("Menyiapkan ${file.name}…", 0)
            TdEngine.download(file.fileId, { f ->
                if (f.local.isDownloadingCompleted && f.local.path.isNotBlank()) {
                    transfers.remove(file.fileId); hideProgress()
                    openExternal(file.copy(localPath = f.local.path))
                }
            }, { err -> transfers.remove(file.fileId); hideProgress(); toast("Gagal: $err") })
            pendingExternal = file
            return
        }
        thread {
            try {
                val dir = File(cacheDir, "share").apply { mkdirs() }
                val dest = File(dir, File(file.name).name)
                File(file.localPath).copyTo(dest, overwrite = true)
                runOnUiThread {
                    val uri = Uri.Builder().scheme("content")
                        .authority("id.faygo.faydrive.share")
                        .appendPath(dest.name).build()
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, file.mime.ifBlank { "*/*" })
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try { startActivity(intent) }
                    catch (e: Exception) { toast("Tidak ada aplikasi untuk membuka file ini.") }
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Gagal membuka: ${e.message}") }
            }
        }
    }

    // ---------- pengaturan ----------
    private fun showSettings() {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(headerBar("Pengaturan", "Akun, tampilan, dan keamanan") { showHome() })
        val (sv, col) = scrollColumn()
        col.setPadding(dp(20), dp(6), dp(20), dp(24))

        val me = TdEngine.me
        val accountCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = rounded(card, 18)
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        accountCard.addView(label("👤 Akun Telegram", 16, textMain, bold = true))
        accountCard.addView(space(8))
        accountCard.addView(label(
            if (me != null) "${me.firstName} ${me.lastName}\n${me.phoneNumber}" +
                if (me.isPremium) "\nTelegram Premium (batas file 4 GB)" else "\nBatas file 2 GB per file"
            else "Memuat akun…", 14, textMuted))
        accountCard.addView(space(8))
        accountCard.addView(label("Status koneksi: ${TdEngine.connectionText}", 13, accent))
        col.addView(accountCard)
        col.addView(space(18))

        col.addView(ghostButton(if (dark) "☀️  Ganti ke mode terang" else "🌙  Ganti ke mode gelap") {
            dark = !dark
            getSharedPreferences("faydrive_ui", MODE_PRIVATE).edit().putBoolean("dark", dark).apply()
            showSettings()
        })
        col.addView(space(12))
        col.addView(ghostButton("🔑  Ganti api_id / api_hash") {
            AlertDialog.Builder(this)
                .setTitle("Ganti kunci aplikasi?")
                .setMessage("Kamu akan keluar dari akun ini di FayDrive. File di Telegram tetap aman.")
                .setPositiveButton("Keluar & ganti") { _, _ ->
                    TdEngine.logout {
                        Vault.remove(this, "api_id"); Vault.remove(this, "api_hash")
                        showApiKeyScreen(null)
                    }
                }
                .setNegativeButton("Batal", null).show()
        })
        col.addView(space(12))
        col.addView(ghostButton("🚪  Keluar dari akun") {
            AlertDialog.Builder(this)
                .setTitle("Keluar dari FayDrive?")
                .setMessage("Sesi di HP ini diakhiri. File tetap tersimpan di Telegram kamu.")
                .setPositiveButton("Keluar") { _, _ ->
                    showLoading("Keluar…")
                    TdEngine.logout { /* status otorisasi berikutnya menampilkan layar nomor HP */ }
                }
                .setNegativeButton("Batal", null).show()
        })
        col.addView(space(12))
        col.addView(Button(this).apply {
            text = "🧹  Hapus semua data lokal"; textSize = 15f; setTextColor(danger)
            background = rounded(card, 16); isAllCaps = false; minimumHeight = dp(48)
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Hapus semua data lokal?")
                    .setMessage("Sesi, kunci aplikasi, dan cache di HP ini dihapus. " +
                        "File di Telegram tidak ikut terhapus. Aplikasi akan dimulai ulang.")
                    .setPositiveButton("Hapus") { _, _ -> wipeLocalData() }
                    .setNegativeButton("Batal", null).show()
            }
        })
        col.addView(space(24))
        col.addView(label("Tentang FayDrive 1.0.0", 16, textMain, bold = true))
        col.addView(space(8))
        col.addView(label(
            "FayDrive menyimpan file di channel privat dan Pesan Tersimpan akun Telegram kamu sendiri, " +
            "lewat TDLib resmi Telegram. Tidak ada server FayDrive; file tidak melewati pihak lain.\n\n" +
            "• Batas per file: 2 GB (4 GB dengan Telegram Premium)\n" +
            "• Pakai akunmu sendiri dan patuhi aturan Telegram\n" +
            "• File yang sangat penting tetap simpan cadangannya di tempat lain\n" +
            "• Aplikasi independen, tidak berafiliasi dengan Telegram",
            14, textMuted))
        wrap.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        setScreen(wrap)
    }

    private fun wipeLocalData() {
        TdEngine.logout {
            Vault.clearAll(this)
            getSharedPreferences("faydrive_ui", MODE_PRIVATE).edit().clear().apply()
            thread {
                File(filesDir, "tdlib").deleteRecursively()
                File(filesDir, "tdfiles").deleteRecursively()
                cacheDir.deleteRecursively()
                runOnUiThread {
                    val intent = packageManager.getLaunchIntentForPackage(packageName)
                    intent?.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                    finishAffinity()
                    Runtime.getRuntime().exit(0)
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (currentFolder != null) {
            mediaPlayer?.release(); mediaPlayer = null
            currentFolder = null
            showHome()
        } else {
            super.onBackPressed()
        }
    }

    // ---------- format ----------
    private fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble(); var i = 0
        while (value >= 1024 && i < units.lastIndex) { value /= 1024; i++ }
        return if (i == 0) "$bytes B" else String.format(Locale.US, "%.1f %s", value, units[i])
    }

    private fun formatDate(epochSec: Int): String =
        SimpleDateFormat("d MMM yyyy", Locale("id", "ID")).format(Date(epochSec * 1000L))
}
