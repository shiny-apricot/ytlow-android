package com.ytlow.app

import android.Manifest
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.text.method.ScrollingMovementMethod
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var tvVersion: TextView
    private lateinit var etInput: EditText
    private lateinit var btnPaste: Button
    private lateinit var spQuality: Spinner
    private lateinit var cbAudioOnly: CheckBox
    private lateinit var cbPlaylist: CheckBox
    private lateinit var cbPreferMp4: CheckBox
    private lateinit var btnPreviewOrSearch: Button
    private lateinit var btnDirectDownload: Button
    private lateinit var btnCancel: Button
    private lateinit var cardPreview: LinearLayout
    private lateinit var ivPreviewThumb: ImageView
    private lateinit var tvPreviewTitle: TextView
    private lateinit var tvPreviewMeta: TextView
    private lateinit var btnClosePreview: Button
    private lateinit var tvPreviewDesc: TextView
    private lateinit var tvToggleDesc: TextView
    private lateinit var btnPreviewDownload: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var tvStatus: TextView
    private lateinit var lvResults: ListView
    private lateinit var btnUpdateEngine: Button
    private lateinit var btnUpdateApp: Button

    private val executor = Executors.newSingleThreadExecutor()
    private val currentResults = mutableListOf<SearchItem>()
    private lateinit var resultsAdapter: SearchResultAdapter

    @Volatile
    private var engineReady = false

    @Volatile
    private var isBusy = false

    @Volatile
    private var activeProcessId: String? = null

    private var activePreview: VideoPreview? = null
    private var isDescExpanded = false
    private var pendingDownloadUrl: String? = null
    private var waitingForInstallResult = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvVersion = findViewById(R.id.tvVersion)
        etInput = findViewById(R.id.etInput)
        btnPaste = findViewById(R.id.btnPaste)
        spQuality = findViewById(R.id.spQuality)
        cbAudioOnly = findViewById(R.id.cbAudioOnly)
        cbPlaylist = findViewById(R.id.cbPlaylist)
        cbPreferMp4 = findViewById(R.id.cbPreferMp4)
        btnPreviewOrSearch = findViewById(R.id.btnPreviewOrSearch)
        btnDirectDownload = findViewById(R.id.btnDirectDownload)
        btnCancel = findViewById(R.id.btnCancel)
        cardPreview = findViewById(R.id.cardPreview)
        ivPreviewThumb = findViewById(R.id.ivPreviewThumb)
        tvPreviewTitle = findViewById(R.id.tvPreviewTitle)
        tvPreviewMeta = findViewById(R.id.tvPreviewMeta)
        btnClosePreview = findViewById(R.id.btnClosePreview)
        tvPreviewDesc = findViewById(R.id.tvPreviewDesc)
        tvToggleDesc = findViewById(R.id.tvToggleDesc)
        btnPreviewDownload = findViewById(R.id.btnPreviewDownload)
        progressBar = findViewById(R.id.progressBar)
        tvStatus = findViewById(R.id.tvStatus)
        lvResults = findViewById(R.id.lvResults)
        btnUpdateEngine = findViewById(R.id.btnUpdateEngine)
        btnUpdateApp = findViewById(R.id.btnUpdateApp)

        tvVersion.text = "v${BuildConfig.VERSION_NAME}"

        val qualityAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            QualityPreset.values().map { it.label }
        )
        qualityAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spQuality.adapter = qualityAdapter
        spQuality.setSelection(0)
        spQuality.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                activePreview?.let { updatePreviewDownloadButtonLabel(it) }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        resultsAdapter = SearchResultAdapter(this, currentResults)
        lvResults.adapter = resultsAdapter

        handleIncomingIntent(intent)
        initializeEngine()

        btnPaste.setOnClickListener { pasteFromClipboard() }

        btnPreviewOrSearch.setOnClickListener { triggerPreviewOrSearch() }
        btnDirectDownload.setOnClickListener { triggerDirectDownload() }

        etInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                triggerPreviewOrSearch()
                true
            } else {
                false
            }
        }

        btnClosePreview.setOnClickListener {
            cardPreview.visibility = View.GONE
            activePreview = null
        }

        tvPreviewDesc.movementMethod = ScrollingMovementMethod()
        tvToggleDesc.setOnClickListener {
            isDescExpanded = !isDescExpanded
            tvPreviewDesc.maxLines = if (isDescExpanded) 9 else 3
            tvPreviewDesc.scrollTo(0, 0)
            tvToggleDesc.text = if (isDescExpanded) "Açıklamayı daralt" else "Açıklamayı genişlet"
        }

        btnPreviewDownload.setOnClickListener {
            if (!engineReady || isBusy) return@setOnClickListener
            val targetUrl = activePreview?.url ?: return@setOnClickListener
            requestDownloadWithPermissionCheck(targetUrl)
        }

        btnCancel.setOnClickListener {
            val pid = activeProcessId
            if (pid != null) {
                YoutubeDL.getInstance().destroyProcessById(pid)
                tvStatus.text = "İptal ediliyor..."
            }
        }

        btnUpdateEngine.setOnClickListener {
            if (!engineReady || isBusy) return@setOnClickListener
            updateEngine(silentIfUpToDate = false)
        }

        btnUpdateApp.setOnClickListener {
            if (isBusy) return@setOnClickListener
            checkAndInstallAppUpdate()
        }

        lvResults.setOnItemClickListener { _, _, position, _ ->
            if (isBusy || !engineReady) return@setOnItemClickListener
            val item = currentResults.getOrNull(position) ?: return@setOnItemClickListener
            etInput.setText(item.url)
            fetchPreview(item.url)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (waitingForInstallResult) {
            waitingForInstallResult = false
            tvStatus.text =
                "Kurulum ekranından dönüldü. 'Uygulama yüklenmedi' hatası aldıysanız " +
                "eski sürümü kaldırıp yeni APK'yı kurun."
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_WRITE_STORAGE) {
            val url = pendingDownloadUrl ?: return
            pendingDownloadUrl = null
            startDownload(url)
        }
    }

    override fun onDestroy() {
        activeProcessId?.let { pid ->
            try {
                YoutubeDL.getInstance().destroyProcessById(pid)
            } catch (_: Exception) {
                // Best-effort cleanup on exit.
            }
        }
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun pasteFromClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clipText = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
        if (clipText.isNullOrEmpty()) {
            tvStatus.text = "Panoda kopyalanmış metin yok."
            return
        }
        val extracted = YtLowCore.extractFirstUrl(clipText) ?: clipText
        etInput.setText(extracted)
        if (engineReady && !isBusy && YtLowCore.isUrl(extracted)) {
            fetchPreview(YtLowCore.normalizeUrl(extracted))
        }
    }

    private fun triggerPreviewOrSearch() {
        val raw = etInput.text.toString().trim()
        if (!validateReadyInput(raw)) return
        if (YtLowCore.isUrl(raw)) {
            fetchPreview(YtLowCore.normalizeUrl(raw))
        } else {
            startSearch(raw)
        }
    }

    private fun triggerDirectDownload() {
        val raw = etInput.text.toString().trim()
        if (!validateReadyInput(raw)) return
        if (YtLowCore.isUrl(raw)) {
            requestDownloadWithPermissionCheck(YtLowCore.normalizeUrl(raw))
        } else {
            startSearch(raw)
        }
    }

    private fun validateReadyInput(raw: String): Boolean {
        if (raw.isEmpty()) {
            tvStatus.text = "Lütfen bir YouTube linki veya arama kelimesi girin."
            return false
        }
        if (!engineReady) {
            tvStatus.text = "Motor henüz hazırlanıyor, birkaç saniye bekleyin..."
            return false
        }
        if (isBusy) {
            tvStatus.text = "Devam eden işlem bitene kadar bekleyin."
            return false
        }
        return true
    }

    private fun requestDownloadWithPermissionCheck(url: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingDownloadUrl = url
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                    REQ_WRITE_STORAGE
                )
                return
            }
        }
        startDownload(url)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
            val extracted = YtLowCore.extractFirstUrl(shared)
            if (extracted != null) {
                etInput.setText(extracted)
                if (engineReady && !isBusy) {
                    fetchPreview(extracted)
                } else {
                    tvStatus.text = "Link alındı. İndirmek veya önizlemek için dokunun."
                }
            }
        }
    }

    private fun initializeEngine() {
        setBusyState(true, "İndirme motoru hazırlanıyor...", cancellable = false)
        executor.execute {
            try {
                YoutubeDL.getInstance().init(applicationContext)
                FFmpeg.getInstance().init(applicationContext)
                engineReady = true

                val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                val updatedOnce = prefs.getBoolean(KEY_YTDLP_UPDATED_ONCE, false)
                if (!updatedOnce) {
                    runOnUiThread {
                        tvStatus.text = "İlk kurulum: yt-dlp motoru güncelleniyor (~3 MB)..."
                    }
                    try {
                        YoutubeDL.getInstance().updateYoutubeDL(
                            applicationContext,
                            YoutubeDL.UpdateChannel.STABLE
                        )
                        prefs.edit().putBoolean(KEY_YTDLP_UPDATED_ONCE, true).apply()
                        runOnUiThread {
                            setBusyState(
                                false,
                                "Hazır (v${BuildConfig.VERSION_NAME}, motor güncel).",
                                cancellable = false
                            )
                        }
                    } catch (ue: Exception) {
                        runOnUiThread {
                            setBusyState(
                                false,
                                "Hazır (motor güncellemesi atlandı: ${ue.message}).",
                                cancellable = false
                            )
                        }
                    }
                } else {
                    runOnUiThread {
                        setBusyState(
                            false,
                            "Hazır (v${BuildConfig.VERSION_NAME}). Varsayılan en düşük kalite.",
                            cancellable = false
                        )
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setBusyState(false, "Motor başlatılamadı: ${e.message}", cancellable = false)
                }
            }
        }
    }

    private fun fetchPreview(url: String) {
        val pid = "ytlow_preview_${System.currentTimeMillis()}"
        activeProcessId = pid
        val playlistMode = YtLowCore.shouldDownloadPlaylist(url, cbPlaylist.isChecked)
        setBusyState(true, "Düşük veriyle önizleme alınıyor...", cancellable = true)

        executor.execute {
            try {
                val request = YoutubeDLRequest(url)
                request.addOption("--dump-single-json")
                request.addOption("--no-warnings")
                request.addOption("--no-update")
                request.addOption("--skip-download")
                if (playlistMode) {
                    request.addOption("--flat-playlist")
                } else {
                    request.addOption("--no-playlist")
                }

                val response = YoutubeDL.getInstance().execute(request, pid, null)
                val preview = YtLowCore.parseVideoPreviewJson(response.out, url)
                    ?: throw IOException("Video bilgisi okunamadı.")

                val bitmap = fetchBitmapOrNull(preview.thumbnailUrl)
                runOnUiThread {
                    renderPreviewCard(preview, bitmap)
                    setBusyState(false, "Önizleme hazır. İstersen doğrudan indirebilirsin.", cancellable = false)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setBusyState(false, "Önizleme hatası: ${e.message}", cancellable = false)
                }
            } finally {
                if (activeProcessId == pid) {
                    activeProcessId = null
                }
            }
        }
    }

    private fun renderPreviewCard(preview: VideoPreview, bitmap: Bitmap?) {
        activePreview = preview
        isDescExpanded = false
        tvPreviewTitle.text = preview.title

        val metaParts = mutableListOf(preview.channel)
        if (preview.isPlaylist && preview.playlistCount != null) {
            metaParts.add("${preview.playlistCount} video")
        } else {
            metaParts.add(YtLowCore.formatDuration(preview.durationSec))
        }
        val views = YtLowCore.formatViewCount(preview.viewCount)
        if (views.isNotEmpty()) metaParts.add(views)
        tvPreviewMeta.text = metaParts.joinToString(" • ")

        if (bitmap != null) {
            ivPreviewThumb.visibility = View.VISIBLE
            ivPreviewThumb.setImageBitmap(bitmap)
        } else {
            ivPreviewThumb.visibility = View.GONE
        }

        if (preview.description.isNotBlank()) {
            tvPreviewDesc.visibility = View.VISIBLE
            tvPreviewDesc.maxLines = 3
            tvPreviewDesc.text = preview.description
            if (preview.description.length > 140 || preview.description.count { it == '\n' } >= 3) {
                tvToggleDesc.visibility = View.VISIBLE
                tvToggleDesc.text = "Açıklamayı genişlet"
            } else {
                tvToggleDesc.visibility = View.GONE
            }
        } else {
            tvPreviewDesc.visibility = View.VISIBLE
            tvPreviewDesc.text = "(Açıklama yok)"
            tvToggleDesc.visibility = View.GONE
        }

        updatePreviewDownloadButtonLabel(preview)
        cardPreview.visibility = View.VISIBLE
    }

    private fun updatePreviewDownloadButtonLabel(preview: VideoPreview) {
        val quality = QualityPreset.values().getOrElse(spQuality.selectedItemPosition) {
            QualityPreset.LOWEST
        }
        btnPreviewDownload.text = if (preview.isPlaylist) {
            "Playlisti İndir (${quality.label})"
        } else {
            "Bu Videoyu İndir (${quality.label})"
        }
    }

    private fun updateEngine(silentIfUpToDate: Boolean) {
        setBusyState(true, "yt-dlp motoru kontrol ediliyor (~3 MB)...", cancellable = false)
        executor.execute {
            try {
                val status = YoutubeDL.getInstance().updateYoutubeDL(
                    applicationContext,
                    YoutubeDL.UpdateChannel.STABLE
                )
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_YTDLP_UPDATED_ONCE, true)
                    .apply()
                val msg = when (status) {
                    YoutubeDL.UpdateStatus.DONE -> "yt-dlp motoru başarıyla güncellendi."
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE ->
                        if (silentIfUpToDate) "Hazır." else "yt-dlp motoru zaten en güncel sürümde."
                    else -> "Motor kontrolü tamamlandı."
                }
                runOnUiThread {
                    setBusyState(false, msg, cancellable = false)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setBusyState(false, "Motor güncellenemedi: ${e.message}", cancellable = false)
                }
            }
        }
    }

    private fun checkAndInstallAppUpdate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()
        ) {
            tvStatus.text = "Lütfen açılan ekranda 'Bilinmeyen uygulamaları yükle' iznini açın."
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName")
            )
            startActivity(permIntent)
            return
        }

        setBusyState(true, "Uygulama güncellemesi kontrol ediliyor...", cancellable = false)
        executor.execute {
            try {
                val releaseJson = fetchTextUrl(GITHUB_LATEST_RELEASE_API)
                val obj = JSONObject(releaseJson)
                val remoteTag = obj.optString("tag_name", "").trim()
                if (!YtLowCore.isNewerVersion(remoteTag, BuildConfig.VERSION_NAME)) {
                    runOnUiThread {
                        setBusyState(
                            false,
                            "Uygulama zaten güncel (v${BuildConfig.VERSION_NAME}).",
                            cancellable = false
                        )
                    }
                    return@execute
                }

                val asset = YtLowCore.selectReleaseApkAsset(
                    releaseJson,
                    Build.SUPPORTED_ABIS.toList()
                ) ?: throw IOException("Release içinde uygun APK bulunamadı.")

                val (assetName, downloadUrl) = asset
                runOnUiThread {
                    tvStatus.text = "Yeni sürüm $remoteTag indiriliyor ($assetName)..."
                }

                val updatesDir = File(cacheDir, "updates")
                updatesDir.mkdirs()
                updatesDir.listFiles()?.forEach { it.delete() }

                val tmpFile = File(updatesDir, "$assetName.tmp")
                val apkFile = File(updatesDir, assetName)
                try {
                    downloadFileWithProgress(downloadUrl, tmpFile)
                    if (!tmpFile.renameTo(apkFile)) {
                        throw IOException("İndirilen APK dosyası hazırlanamadı.")
                    }
                } catch (e: Exception) {
                    tmpFile.delete()
                    throw e
                }

                val contentUri = FileProvider.getUriForFile(
                    this,
                    "${packageName}.fileprovider",
                    apkFile
                )
                runOnUiThread {
                    setBusyState(false, "$remoteTag indirildi, kurulum açılıyor...", cancellable = false)
                    waitingForInstallResult = true
                    val installIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(contentUri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(installIntent)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setBusyState(false, "Güncelleme hatası: ${e.message}", cancellable = false)
                }
            }
        }
    }

    private fun startSearch(query: String) {
        val pid = "ytlow_search_${System.currentTimeMillis()}"
        activeProcessId = pid
        setBusyState(true, "'$query' aranıyor (düşük veri)...", cancellable = true)
        executor.execute {
            try {
                val request = YoutubeDLRequest("ytsearch8:$query")
                request.addOption("--flat-playlist")
                request.addOption("--dump-json")
                request.addOption("--no-warnings")
                request.addOption("--no-update")
                request.addOption("--skip-download")

                val response = YoutubeDL.getInstance().execute(request, pid, null)
                val parsed = YtLowCore.parseSearchJsonLines(response.out)
                runOnUiThread {
                    currentResults.clear()
                    currentResults.addAll(parsed)
                    resultsAdapter.notifyDataSetChanged()
                    val msg = if (parsed.isEmpty()) {
                        "Sonuç bulunamadı."
                    } else {
                        "${parsed.size} sonuç bulundu. Önizlemek için dokunun."
                    }
                    setBusyState(false, msg, cancellable = false)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setBusyState(false, "Arama hatası: ${e.message}", cancellable = false)
                }
            } finally {
                if (activeProcessId == pid) {
                    activeProcessId = null
                }
            }
        }
    }

    private fun startDownload(url: String) {
        val audioOnly = cbAudioOnly.isChecked
        val forcePlaylist = cbPlaylist.isChecked
        val preferMp4 = cbPreferMp4.isChecked
        val quality = QualityPreset.values().getOrElse(spQuality.selectedItemPosition) {
            QualityPreset.LOWEST
        }
        val playlistMode = YtLowCore.shouldDownloadPlaylist(url, forcePlaylist)
        val ambiguousNote = if (!forcePlaylist && YtLowCore.hasAmbiguousListParam(url)) {
            "Not: Karışık linkte sadece tek video indiriliyor. "
        } else {
            ""
        }

        val pid = "ytlow_dl_${System.currentTimeMillis()}"
        activeProcessId = pid
        setBusyState(true, "${ambiguousNote}${quality.label} indiriliyor...", cancellable = true)
        executor.execute {
            val baseExternal = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
            val stagingDir = File(baseExternal, "ytlow_staging/${System.currentTimeMillis()}")
            stagingDir.mkdirs()

            try {
                val formatStr = YtLowCore.selectFormat(audioOnly, preferMp4, quality)
                val archiveFile = File(filesDir, ".ytlow_archive.txt")

                fun runDownloadAttempt(extraClientArgs: String?) {
                    val request = buildDownloadRequest(
                        url = url,
                        formatStr = formatStr,
                        archiveFile = archiveFile,
                        stagingDir = stagingDir,
                        playlistMode = playlistMode,
                        extraClientArgs = extraClientArgs
                    )
                    YoutubeDL.getInstance().execute(request, pid) { progress, _, line ->
                        runOnUiThread {
                            if (progress >= 0f) {
                                progressBar.isIndeterminate = false
                                progressBar.progress = progress.toInt().coerceIn(0, 100)
                            }
                            if (line.isNotBlank()) {
                                tvStatus.text = line.take(120)
                            }
                        }
                    }
                }

                try {
                    runDownloadAttempt(null)
                } catch (firstErr: Exception) {
                    val errText = firstErr.message ?: ""
                    if (YtLowCore.shouldRetryWithEngineUpdate(errText)) {
                        runOnUiThread {
                            btnCancel.visibility = View.GONE
                            tvStatus.text = "403/SABR tespit edildi: yt-dlp güncellenip tekrar deneniyor..."
                        }
                        try {
                            YoutubeDL.getInstance().updateYoutubeDL(
                                applicationContext,
                                YoutubeDL.UpdateChannel.STABLE
                            )
                            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                                .edit()
                                .putBoolean(KEY_YTDLP_UPDATED_ONCE, true)
                                .apply()
                        } catch (_: Exception) {
                            // Still try fallback client args below if update failed or already current.
                        }
                        runOnUiThread {
                            btnCancel.visibility = View.VISIBLE
                        }
                        try {
                            runDownloadAttempt(null)
                        } catch (secondErr: Exception) {
                            if (YtLowCore.shouldRetryWithEngineUpdate(secondErr.message ?: "")) {
                                runOnUiThread {
                                    tvStatus.text = "Alternatif YouTube istemcisiyle deneniyor..."
                                }
                                runDownloadAttempt("youtube:player_client=android_vr,web")
                            } else {
                                throw secondErr
                            }
                        }
                    } else {
                        throw firstErr
                    }
                }

                val (exportedCount, destLabel) = exportStagingFiles(stagingDir)
                runOnUiThread {
                    val statusMsg = if (exportedCount == 0) {
                        "Tamamlandı (yeni dosya yok — zaten arşivde olabilir)."
                    } else {
                        "Tamamlandı ($exportedCount dosya -> $destLabel)."
                    }
                    setBusyState(false, statusMsg, cancellable = false)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setBusyState(false, "İndirme hatası: ${e.message}", cancellable = false)
                }
            } finally {
                if (activeProcessId == pid) {
                    activeProcessId = null
                }
                stagingDir.deleteRecursively()
            }
        }
    }

    private fun buildDownloadRequest(
        url: String,
        formatStr: String,
        archiveFile: File,
        stagingDir: File,
        playlistMode: Boolean,
        extraClientArgs: String?,
    ): YoutubeDLRequest {
        val request = YoutubeDLRequest(url)
        request.addOption("-f", formatStr)
        request.addOption("--concurrent-fragments", "8")
        request.addOption("--buffer-size", "16K")
        request.addOption("--continue")
        request.addOption("--no-update")
        request.addOption("--no-write-thumbnail")
        request.addOption("--no-write-subs")
        request.addOption("--no-mtime")
        request.addOption("--download-archive", archiveFile.absolutePath)
        if (!extraClientArgs.isNullOrBlank()) {
            request.addOption("--extractor-args", extraClientArgs)
        }
        if (playlistMode) {
            request.addOption("--yes-playlist")
            request.addOption("--ignore-errors")
            request.addOption(
                "-o",
                "${stagingDir.absolutePath}/%(playlist_index)02d - %(title)s [%(id)s].%(ext)s"
            )
        } else {
            request.addOption("--no-playlist")
            request.addOption(
                "-o",
                "${stagingDir.absolutePath}/%(title)s [%(id)s].%(ext)s"
            )
        }
        return request
    }

    private fun exportStagingFiles(stagingDir: File): Pair<Int, String> {
        val files = stagingDir.walkTopDown()
            .filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
            .toList()

        if (files.isEmpty()) return 0 to ""

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = contentResolver
            var count = 0
            for (src in files) {
                val mimeType = URLConnection.guessContentTypeFromName(src.name)
                    ?: "application/octet-stream"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, src.name)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(
                        MediaStore.Downloads.RELATIVE_PATH,
                        "${Environment.DIRECTORY_DOWNLOADS}${File.separator}ytlow"
                    )
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("MediaStore kaydı oluşturulamadı: ${src.name}")
                try {
                    val out = resolver.openOutputStream(uri)
                        ?: throw IOException("Çıktı akışı açılamadı: ${src.name}")
                    out.use { stream ->
                        src.inputStream().use { input -> input.copyTo(stream) }
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    count += 1
                } catch (e: Exception) {
                    resolver.delete(uri, null, null)
                    throw e
                }
            }
            return count to "Downloads/ytlow"
        }

        val hasLegacyWrite = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
        val (targetDir, destLabel) = if (hasLegacyWrite) {
            @Suppress("DEPRECATION")
            val pubDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "ytlow"
            )
            pubDir to "Downloads/ytlow"
        } else {
            val appDir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir, "ytlow")
            appDir to appDir.absolutePath
        }
        targetDir.mkdirs()
        var count = 0
        for (src in files) {
            val dest = File(targetDir, src.name)
            src.copyTo(dest, overwrite = true)
            count += 1
        }
        return count to destLabel
    }

    private fun fetchBitmapOrNull(imageUrl: String?): Bitmap? {
        if (imageUrl.isNullOrBlank()) return null
        return try {
            val conn = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "YtLow-Android/${BuildConfig.VERSION_NAME}")
            }
            try {
                if (conn.responseCode !in 200..299) return null
                conn.inputStream.use { BitmapFactory.decodeStream(it) }
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchTextUrl(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 15000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "YtLow-Android/${BuildConfig.VERSION_NAME}")
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IOException("HTTP ${conn.responseCode}")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadFileWithProgress(urlStr: String, destFile: File) {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 60000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "YtLow-Android/${BuildConfig.VERSION_NAME}")
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IOException("APK indirilemedi: HTTP ${conn.responseCode}")
            }
            val total = conn.contentLengthLong
            var downloaded = 0L
            val buf = ByteArray(16384)
            conn.inputStream.use { input ->
                destFile.outputStream().use { out ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        downloaded += read
                        if (total > 0) {
                            val pct = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                            runOnUiThread {
                                progressBar.isIndeterminate = false
                                progressBar.progress = pct
                            }
                        }
                    }
                }
            }
            if (total > 0 && downloaded != total) {
                throw IOException("APK indirme tamamlanamadı ($downloaded / $total bayt).")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun setBusyState(busy: Boolean, statusMessage: String, cancellable: Boolean) {
        isBusy = busy
        btnPreviewOrSearch.isEnabled = !busy
        btnDirectDownload.isEnabled = !busy
        btnPreviewDownload.isEnabled = !busy
        btnPaste.isEnabled = !busy
        btnUpdateEngine.isEnabled = !busy
        btnUpdateApp.isEnabled = !busy
        btnCancel.visibility = if (busy && cancellable) View.VISIBLE else View.GONE
        progressBar.visibility = if (busy) View.VISIBLE else View.GONE
        if (busy) {
            progressBar.isIndeterminate = true
        }
        tvStatus.text = statusMessage
    }

    private class SearchResultAdapter(
        context: Context,
        items: List<SearchItem>,
    ) : ArrayAdapter<SearchItem>(context, 0, items) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context)
                .inflate(R.layout.item_search_result, parent, false)
            val item = getItem(position)
            val titleView = view.findViewById<TextView>(R.id.tvItemTitle)
            val metaView = view.findViewById<TextView>(R.id.tvItemMeta)
            if (item != null) {
                titleView.text = item.title
                val dur = YtLowCore.formatDuration(item.durationSec)
                metaView.text = "$dur • ${item.channel}"
            }
            return view
        }
    }

    companion object {
        private const val REQ_WRITE_STORAGE = 1001
        private const val PREFS_NAME = "ytlow_prefs"
        private const val KEY_YTDLP_UPDATED_ONCE = "ytdlp_updated_once"
        private const val GITHUB_LATEST_RELEASE_API =
            "https://api.github.com/repos/shiny-apricot/ytlow-android/releases/latest"
    }
}
