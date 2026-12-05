package com.ytlow.app

import android.Manifest
import android.app.DownloadManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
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
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

data class DownloadedMediaItem(
    val displayTitle: String,
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String,
    val modifiedEpochSec: Long,
    val contentUri: Uri?,
    val localFile: File?,
)

class MainActivity : AppCompatActivity() {

    private lateinit var tvVersion: TextView
    private lateinit var btnMenu: Button
    private lateinit var bannerUpdate: LinearLayout
    private lateinit var tvBannerUpdate: TextView
    private lateinit var btnBannerUpdate: Button
    private lateinit var btnBannerDismiss: Button
    private lateinit var btnTabBrowse: Button
    private lateinit var btnTabDownloads: Button
    private lateinit var paneBrowse: LinearLayout
    private lateinit var paneDownloads: LinearLayout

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
    private lateinit var tvPreviewSizes: TextView
    private lateinit var tvPreviewDesc: TextView
    private lateinit var tvToggleDesc: TextView
    private lateinit var btnPreviewDownload: Button

    private lateinit var progressBar: ProgressBar
    private lateinit var tvStatus: TextView
    private lateinit var lvResults: ListView

    private lateinit var tvDownloadsSummary: TextView
    private lateinit var btnRefreshDownloads: Button
    private lateinit var btnOpenDownloadsFolder: Button
    private lateinit var tvDownloadsEmpty: TextView
    private lateinit var lvDownloads: ListView

    private val ytdlExecutor = Executors.newSingleThreadExecutor()
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val currentResults = mutableListOf<SearchItem>()
    private val downloadedItems = mutableListOf<DownloadedMediaItem>()
    private val previewCache = LinkedHashMap<String, Pair<VideoPreview, Bitmap?>>()

    private lateinit var resultsAdapter: SearchResultAdapter
    private lateinit var downloadsAdapter: DownloadedFileAdapter
    private lateinit var qualityAdapter: ArrayAdapter<String>

    @Volatile
    private var engineReady = false

    @Volatile
    private var isBusy = false

    @Volatile
    private var activeProcessId: String? = null

    private var activePreview: VideoPreview? = null
    private var isDescExpanded = false
    private var suppressMp4InfoPrompt = false
    private var pendingDownloadUrl: String? = null
    private var pendingPreviewUrl: String? = null
    private var isActivityResumed = false
    private var pendingInstallConfirmIntent: Intent? = null

    @Volatile
    private var lastReleasePageUrl: String = GITHUB_LATEST_RELEASE_PAGE

    private val installFeedbackReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                val confirmIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent == null) {
                    openUpdateDownloadPage("Kurulum onay penceresi alınamadı.")
                    return
                }
                if (isActivityResumed) {
                    launchInstallConfirmation(confirmIntent)
                } else {
                    pendingInstallConfirmIntent = confirmIntent
                    setBusyState(
                        false,
                        "Kurulum onayı hazır — devam etmek için uygulamaya dönün.",
                        cancellable = false
                    )
                }
                return
            }

            val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
            val decision = YtLowCore.mapInstallStatus(status, msg)
            if (decision.shouldOpenDownloadPage) {
                openUpdateDownloadPage(decision.statusText)
            } else {
                setBusyState(false, decision.statusText, cancellable = false)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvVersion = findViewById(R.id.tvVersion)
        btnMenu = findViewById(R.id.btnMenu)
        bannerUpdate = findViewById(R.id.bannerUpdate)
        tvBannerUpdate = findViewById(R.id.tvBannerUpdate)
        btnBannerUpdate = findViewById(R.id.btnBannerUpdate)
        btnBannerDismiss = findViewById(R.id.btnBannerDismiss)
        btnTabBrowse = findViewById(R.id.btnTabBrowse)
        btnTabDownloads = findViewById(R.id.btnTabDownloads)
        paneBrowse = findViewById(R.id.paneBrowse)
        paneDownloads = findViewById(R.id.paneDownloads)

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
        tvPreviewSizes = findViewById(R.id.tvPreviewSizes)
        tvPreviewDesc = findViewById(R.id.tvPreviewDesc)
        tvToggleDesc = findViewById(R.id.tvToggleDesc)
        btnPreviewDownload = findViewById(R.id.btnPreviewDownload)

        progressBar = findViewById(R.id.progressBar)
        tvStatus = findViewById(R.id.tvStatus)
        lvResults = findViewById(R.id.lvResults)

        tvDownloadsSummary = findViewById(R.id.tvDownloadsSummary)
        btnRefreshDownloads = findViewById(R.id.btnRefreshDownloads)
        btnOpenDownloadsFolder = findViewById(R.id.btnOpenDownloadsFolder)
        tvDownloadsEmpty = findViewById(R.id.tvDownloadsEmpty)
        lvDownloads = findViewById(R.id.lvDownloads)

        tvVersion.text = "v${BuildConfig.VERSION_NAME}"

        qualityAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            QualityPreset.values().map { it.label }.toMutableList()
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
        cbAudioOnly.setOnCheckedChangeListener { _, _ ->
            refreshQualitySpinnerLabels()
            activePreview?.let { updatePreviewDownloadButtonLabel(it) }
        }
        cbPreferMp4.setOnCheckedChangeListener { _, isChecked ->
            if (!isChecked || suppressMp4InfoPrompt) return@setOnCheckedChangeListener
            val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_HIDE_MP4_INFO, false)) {
                showMp4InfoDialog()
            }
        }

        resultsAdapter = SearchResultAdapter(this, currentResults)
        lvResults.adapter = resultsAdapter

        downloadsAdapter = DownloadedFileAdapter(
            context = this,
            items = downloadedItems,
            onShare = { item -> shareDownloadedItem(item) },
            onDelete = { item -> confirmDeleteDownloadedItem(item) }
        )
        lvDownloads.adapter = downloadsAdapter

        btnTabBrowse.setOnClickListener { showBrowseTab() }
        btnTabDownloads.setOnClickListener { showDownloadsTab() }
        btnRefreshDownloads.setOnClickListener { loadDownloadedFiles() }
        btnOpenDownloadsFolder.setOnClickListener { openDownloadsFolder() }

        lvDownloads.setOnItemClickListener { _, _, position, _ ->
            val item = downloadedItems.getOrNull(position) ?: return@setOnItemClickListener
            openDownloadedItem(item)
        }

        handleIncomingIntent(intent)
        ContextCompat.registerReceiver(
            this,
            installFeedbackReceiver,
            IntentFilter(InstallResultReceiver.ACTION_INSTALL_FEEDBACK),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        initializeEngine()
        loadDownloadedFiles()
        checkForAppUpdateSilently()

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
            refreshQualitySpinnerLabels()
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

        btnMenu.setOnClickListener { anchor ->
            showHeaderMenu(anchor)
        }

        btnBannerUpdate.setOnClickListener {
            bannerUpdate.visibility = View.GONE
            if (!isBusy) {
                checkAndInstallAppUpdate()
            }
        }

        btnBannerDismiss.setOnClickListener {
            bannerUpdate.visibility = View.GONE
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
        showBrowseTab()
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        val queuedConfirm = pendingInstallConfirmIntent
        if (queuedConfirm != null) {
            pendingInstallConfirmIntent = null
            launchInstallConfirmation(queuedConfirm)
        }
    }

    override fun onPause() {
        isActivityResumed = false
        super.onPause()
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
        try {
            unregisterReceiver(installFeedbackReceiver)
        } catch (_: IllegalArgumentException) {
            // Receiver already unregistered.
        }
        activeProcessId?.let { pid ->
            try {
                YoutubeDL.getInstance().destroyProcessById(pid)
            } catch (_: Exception) {
                // Best-effort cleanup on exit.
            }
        }
        ytdlExecutor.shutdownNow()
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun showBrowseTab() {
        paneBrowse.visibility = View.VISIBLE
        paneDownloads.visibility = View.GONE
        btnTabBrowse.setBackgroundResource(R.drawable.bg_btn_primary)
        btnTabBrowse.setTextColor(0xFFFFFFFF.toInt())
        btnTabDownloads.setBackgroundResource(R.drawable.bg_btn_secondary)
        btnTabDownloads.setTextColor(0xFFD0D7E2.toInt())
    }

    private fun showDownloadsTab() {
        paneBrowse.visibility = View.GONE
        paneDownloads.visibility = View.VISIBLE
        btnTabDownloads.setBackgroundResource(R.drawable.bg_btn_primary)
        btnTabDownloads.setTextColor(0xFFFFFFFF.toInt())
        btnTabBrowse.setBackgroundResource(R.drawable.bg_btn_secondary)
        btnTabBrowse.setTextColor(0xFFD0D7E2.toInt())
        loadDownloadedFiles()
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
                    pendingPreviewUrl = extracted
                }
            }
        }
    }

    private fun initializeEngine() {
        setBusyState(true, "İndirme motoru hazırlanıyor...", cancellable = false)
        ytdlExecutor.execute {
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
                    } catch (_: Exception) {
                        // Continue ready even if first-boot update fails offline.
                    }
                }

                runOnUiThread {
                    setBusyState(
                        false,
                        "Hazır (v${BuildConfig.VERSION_NAME}). Varsayılan en düşük kalite.",
                        cancellable = false
                    )
                    val queued = pendingPreviewUrl
                    pendingPreviewUrl = null
                    if (!queued.isNullOrBlank()) {
                        fetchPreview(queued)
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
        val playlistMode = YtLowCore.shouldDownloadPlaylist(url, cbPlaylist.isChecked)
        val cacheKey = "$url|pl=$playlistMode"
        val cached = synchronized(previewCache) { previewCache[cacheKey] }
        if (cached != null) {
            renderPreviewCard(cached.first, cached.second)
            tvStatus.text = "Önizleme önbellekten açıldı."
            return
        }

        val ytVideoId = YtLowCore.extractYouTubeVideoId(url)
        if (!playlistMode && ytVideoId != null) {
            setBusyState(true, "Hızlı önizleme alınıyor...", cancellable = false)
            ioExecutor.execute {
                val fastPreview = try {
                    YtLowCore.parseInnerTubePlayerJson(fetchInnerTubePlayerJson(ytVideoId), url)
                } catch (_: Exception) {
                    null
                } ?: try {
                    YtLowCore.parseOEmbedJson(fetchOEmbedJson(ytVideoId), ytVideoId, url)
                } catch (_: Exception) {
                    null
                }

                if (fastPreview != null) {
                    val bitmap = fetchBitmapOrNull(fastPreview.thumbnailUrl)
                    cachePreview(cacheKey, fastPreview, bitmap)
                    runOnUiThread {
                        renderPreviewCard(fastPreview, bitmap)
                        val note = if (fastPreview.sizeSummary != null) {
                            "Hızlı önizleme hazır. Kalite seçip indirebilirsin."
                        } else {
                            "Temel önizleme hazır. Kalite seçip indirebilirsin."
                        }
                        setBusyState(false, note, cancellable = false)
                    }
                    return@execute
                }

                runOnUiThread {
                    if (engineReady) {
                        fetchPreviewViaYtDlp(url, cacheKey, playlistMode = false)
                    } else {
                        setBusyState(false, "Önizleme alınamadı (motor hazırlanıyor).", cancellable = false)
                    }
                }
            }
            return
        }

        fetchPreviewViaYtDlp(url, cacheKey, playlistMode)
    }

    private fun fetchPreviewViaYtDlp(url: String, cacheKey: String, playlistMode: Boolean) {
        val pid = "ytlow_preview_${System.currentTimeMillis()}"
        activeProcessId = pid
        setBusyState(true, "Video bilgileri alınıyor...", cancellable = true)

        ytdlExecutor.execute {
            try {
                val request = YoutubeDLRequest(url)
                request.addOption("--dump-single-json")
                request.addOption("--no-warnings")
                request.addOption("--no-update")
                request.addOption("--skip-download")
                request.addOption("--extractor-args", "youtube:skip=translated_subs")
                if (playlistMode) {
                    request.addOption("--flat-playlist")
                } else {
                    request.addOption("--no-playlist")
                }

                val response = YoutubeDL.getInstance().execute(request, pid) { _, _, line ->
                    if ("Solving JS" in line || "player" in line) {
                        runOnUiThread {
                            tvStatus.text = "YouTube doğrulaması çözülüyor (biraz sürebilir)..."
                        }
                    }
                }
                val preview = YtLowCore.parseVideoPreviewJson(response.out, url)
                    ?: throw IOException("Video bilgisi okunamadı.")

                val bitmap = fetchBitmapOrNull(preview.thumbnailUrl)
                cachePreview(cacheKey, preview, bitmap)

                runOnUiThread {
                    renderPreviewCard(preview, bitmap)
                    setBusyState(false, "Önizleme hazır. Kalite seçip indirebilirsin.", cancellable = false)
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

    private fun cachePreview(cacheKey: String, preview: VideoPreview, bitmap: Bitmap?) {
        synchronized(previewCache) {
            previewCache[cacheKey] = preview to bitmap
            if (previewCache.size > 12) {
                val oldestKey = previewCache.keys.firstOrNull()
                if (oldestKey != null) previewCache.remove(oldestKey)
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

        val summary = preview.sizeSummary
        if (summary != null) {
            val pills = mutableListOf<String>()
            YtLowCore.formatBytesMb(summary.audioMinBytes).takeIf { it.isNotEmpty() }?.let {
                pills.add("Ses ~$it")
            }
            YtLowCore.formatBytesMb(summary.videoSizes[QualityPreset.LOWEST]).takeIf { it.isNotEmpty() }?.let {
                pills.add("En Düşük ~$it")
            }
            YtLowCore.formatBytesMb(summary.videoSizes[QualityPreset.P360]).takeIf { it.isNotEmpty() }?.let {
                pills.add("360p ~$it")
            }
            YtLowCore.formatBytesMb(summary.videoSizes[QualityPreset.P720]).takeIf { it.isNotEmpty() }?.let {
                pills.add("720p ~$it")
            }
            if (pills.isNotEmpty()) {
                tvPreviewSizes.visibility = View.VISIBLE
                tvPreviewSizes.text = pills.joinToString("  •  ")
            } else {
                tvPreviewSizes.visibility = View.GONE
            }
        } else {
            tvPreviewSizes.visibility = View.GONE
        }

        if (preview.description.isNotBlank()) {
            tvPreviewDesc.visibility = View.VISIBLE
            tvPreviewDesc.maxLines = 3
            tvPreviewDesc.text = preview.description
            tvPreviewDesc.scrollTo(0, 0)
            if (preview.description.length > 140 || preview.description.count { it == '\n' } >= 3) {
                tvToggleDesc.visibility = View.VISIBLE
                tvToggleDesc.text = "Açıklamayı genişlet"
            } else {
                tvToggleDesc.visibility = View.GONE
            }
        } else {
            tvPreviewDesc.visibility = View.VISIBLE
            tvPreviewDesc.text = "(Açıklama yok)"
            tvPreviewDesc.scrollTo(0, 0)
            tvToggleDesc.visibility = View.GONE
        }

        refreshQualitySpinnerLabels()
        updatePreviewDownloadButtonLabel(preview)
        cardPreview.visibility = View.VISIBLE
    }

    private fun refreshQualitySpinnerLabels() {
        val selected = spQuality.selectedItemPosition.coerceAtLeast(0)
        val audioOnly = cbAudioOnly.isChecked
        val summary = activePreview?.sizeSummary
        val newLabels = QualityPreset.values().map { preset ->
            YtLowCore.formatQualityLabel(preset, audioOnly, summary)
        }
        qualityAdapter.clear()
        qualityAdapter.addAll(newLabels)
        qualityAdapter.notifyDataSetChanged()
        spQuality.setSelection(selected.coerceIn(0, QualityPreset.values().size - 1))
    }

    private fun updatePreviewDownloadButtonLabel(preview: VideoPreview) {
        val quality = QualityPreset.values().getOrElse(spQuality.selectedItemPosition) {
            QualityPreset.LOWEST
        }
        val label = YtLowCore.formatQualityLabel(quality, cbAudioOnly.isChecked, preview.sizeSummary)
        btnPreviewDownload.text = if (preview.isPlaylist) {
            "Playlisti İndir ($label)"
        } else {
            "Bu Videoyu İndir ($label)"
        }
    }

    private fun showHeaderMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, MENU_APP_UPDATE, 0, "Uygulama Güncelle")
        popup.menu.add(0, MENU_ENGINE_UPDATE, 1, "Motoru Güncelle (yt-dlp)")
        popup.menu.add(0, MENU_OPEN_RELEASES, 2, "İndirme Sayfasını Aç (GitHub)")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_APP_UPDATE -> {
                    if (isBusy) {
                        Toast.makeText(this, "Devam eden işlem bitene kadar bekleyin.", Toast.LENGTH_SHORT).show()
                    } else {
                        checkAndInstallAppUpdate()
                    }
                    true
                }
                MENU_ENGINE_UPDATE -> {
                    if (!engineReady || isBusy) {
                        Toast.makeText(this, "Motor henüz hazır değil veya işlem sürüyor.", Toast.LENGTH_SHORT).show()
                    } else {
                        updateEngine(silentIfUpToDate = false)
                    }
                    true
                }
                MENU_OPEN_RELEASES -> {
                    val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(lastReleasePageUrl))
                    try {
                        startActivity(browserIntent)
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(this, "Tarayıcı açılamadı: $lastReleasePageUrl", Toast.LENGTH_LONG).show()
                    }
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun showMp4InfoDialog() {
        if (isDestroyed || isFinishing) return
        AlertDialog.Builder(this)
            .setTitle("MP4 Uyumluluk Modu")
            .setMessage(
                "Varsayılan modda (işaretsiz) YtLow en düşük veri tüketimi için WebM/Opus formatını seçer (%20-40 daha küçük dosya).\n\n" +
                    "MP4 kutucuğu işaretlendiğinde ise eski telefonlar, TV'ler veya WhatsApp paylaşımıyla tam uyumlu MP4 video (ve ses modunda M4A) indirilir; ancak dosya boyutu biraz daha büyük olabilir."
            )
            .setPositiveButton("Anladım", null)
            .setNegativeButton("Vazgeç") { _, _ ->
                suppressMp4InfoPrompt = true
                cbPreferMp4.isChecked = false
                suppressMp4InfoPrompt = false
            }
            .setNeutralButton("Tekrar gösterme") { _, _ ->
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_HIDE_MP4_INFO, true)
                    .apply()
            }
            .show()
    }

    private fun checkForAppUpdateSilently() {
        ioExecutor.execute {
            try {
                val releaseJson = fetchTextUrl(GITHUB_LATEST_RELEASE_API)
                val obj = JSONObject(releaseJson)
                val remoteHtmlUrl = obj.optString("html_url", "").trim()
                if (remoteHtmlUrl.startsWith("https://")) {
                    lastReleasePageUrl = remoteHtmlUrl
                }
                val remoteTag = obj.optString("tag_name", "").trim()
                if (YtLowCore.isNewerVersion(remoteTag, BuildConfig.VERSION_NAME)) {
                    runOnUiThread {
                        if (!isDestroyed && !isFinishing) {
                            tvBannerUpdate.text = "Yeni sürüm $remoteTag mevcut!"
                            bannerUpdate.visibility = View.VISIBLE
                        }
                    }
                }
            } catch (_: Exception) {
                // Keep silent when offline or rate-limited on startup.
            }
        }
    }

    private fun updateEngine(silentIfUpToDate: Boolean) {
        setBusyState(true, "yt-dlp motoru kontrol ediliyor (~3 MB)...", cancellable = false)
        ytdlExecutor.execute {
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
        ytdlExecutor.execute {
            try {
                val releaseJson = fetchTextUrl(GITHUB_LATEST_RELEASE_API)
                val obj = JSONObject(releaseJson)
                val remoteHtmlUrl = obj.optString("html_url", "").trim()
                if (remoteHtmlUrl.startsWith("https://")) {
                    lastReleasePageUrl = remoteHtmlUrl
                }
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

                runOnUiThread {
                    tvStatus.text = "$remoteTag indirildi, kurulum hazırlanıyor..."
                }
                try {
                    installApkViaPackageInstaller(apkFile)
                    runOnUiThread {
                        setBusyState(false, "$remoteTag kurulum onayı bekleniyor...", cancellable = false)
                    }
                } finally {
                    apkFile.delete()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    openUpdateDownloadPage("Uygulama içi güncelleme başarısız (${e.message}).")
                }
            }
        }
    }

    private fun launchInstallConfirmation(confirmIntent: Intent) {
        try {
            startActivity(confirmIntent)
        } catch (e: Exception) {
            openUpdateDownloadPage("Kurulum ekranı açılamadı (${e.message}).")
        }
    }

    private fun installApkViaPackageInstaller(apkFile: File) {
        val installer = packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(packageName)
        val sessionId = installer.createSession(params)
        var session: PackageInstaller.Session? = null
        try {
            session = installer.openSession(sessionId)
            session.openWrite("ytlow_update.apk", 0, apkFile.length()).use { out ->
                apkFile.inputStream().use { input ->
                    input.copyTo(out)
                }
                session.fsync(out)
            }
            val callbackIntent = Intent(this, InstallResultReceiver::class.java)
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(
                this,
                SESSION_REQ_CODE,
                callbackIntent,
                flags
            )
            session.commit(pendingIntent.intentSender)
        } catch (e: Exception) {
            try {
                session?.abandon()
            } catch (_: Exception) {
                // Ignore abandon error.
            }
            throw e
        } finally {
            session?.close()
        }
    }

    private fun openUpdateDownloadPage(reasonMessage: String) {
        setBusyState(false, "$reasonMessage İndirme sayfası açılıyor...", cancellable = false)
        val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(lastReleasePageUrl))
        try {
            startActivity(browserIntent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Tarayıcı açılamadı: $lastReleasePageUrl", Toast.LENGTH_LONG).show()
        }
    }

    private fun startSearch(query: String) {
        val pid = "ytlow_search_${System.currentTimeMillis()}"
        activeProcessId = pid
        setBusyState(true, "'$query' aranıyor (düşük veri)...", cancellable = true)
        ytdlExecutor.execute {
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
        ytdlExecutor.execute {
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
                                tvStatus.text = if ("Solving JS" in line) {
                                    "YouTube doğrulaması çözülüyor..."
                                } else {
                                    line.take(120)
                                }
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
                        "Tamamlandı ($exportedCount dosya -> İndirilenler / $destLabel)."
                    }
                    setBusyState(false, statusMsg, cancellable = false)
                    loadDownloadedFiles()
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
        request.addOption(
            "--extractor-args",
            extraClientArgs ?: "youtube:skip=translated_subs"
        )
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
                val mimeType = guessMediaMimeType(src.name)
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

    private fun loadDownloadedFiles() {
        ioExecutor.execute {
            val collected = mutableListOf<DownloadedMediaItem>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val projection = arrayOf(
                    MediaStore.Downloads._ID,
                    MediaStore.Downloads.DISPLAY_NAME,
                    MediaStore.Downloads.SIZE,
                    MediaStore.Downloads.MIME_TYPE,
                    MediaStore.Downloads.DATE_MODIFIED,
                    MediaStore.Downloads.RELATIVE_PATH,
                )
                val selection =
                    "${MediaStore.Downloads.RELATIVE_PATH} LIKE ? AND ${MediaStore.Downloads.IS_PENDING} = 0"
                val selectionArgs = arrayOf("%ytlow%")
                val sortOrder = "${MediaStore.Downloads.DATE_MODIFIED} DESC"
                try {
                    contentResolver.query(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        projection,
                        selection,
                        selectionArgs,
                        sortOrder
                    )?.use { cursor ->
                        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                        val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                        val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
                        val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE)
                        val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED)

                        while (cursor.moveToNext()) {
                            val name = cursor.getString(nameCol) ?: continue
                            if (name.startsWith(".")) continue
                            val id = cursor.getLong(idCol)
                            val uri = ContentUris.withAppendedId(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                id
                            )
                            val size = cursor.getLong(sizeCol)
                            val mime = cursor.getString(mimeCol)?.takeIf { it.isNotBlank() }
                                ?: guessMediaMimeType(name)
                            val modified = cursor.getLong(dateCol)
                            collected.add(
                                DownloadedMediaItem(
                                    displayTitle = YtLowCore.cleanDisplayTitle(name),
                                    fileName = name,
                                    sizeBytes = size,
                                    mimeType = mime,
                                    modifiedEpochSec = modified,
                                    contentUri = uri,
                                    localFile = null,
                                )
                            )
                        }
                    }
                } catch (_: Exception) {
                    // Fallback gracefully to empty list if MediaStore query fails.
                }
            } else {
                val dirs = mutableListOf(File(filesDir, "ytlow"))
                getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let {
                    dirs.add(File(it, "ytlow"))
                }
                if (ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    @Suppress("DEPRECATION")
                    dirs.add(
                        File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                            "ytlow"
                        )
                    )
                }
                dirs.flatMap { dir ->
                    dir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") } ?: emptyList()
                }.sortedByDescending { it.lastModified() }.forEach { f ->
                    collected.add(
                        DownloadedMediaItem(
                            displayTitle = YtLowCore.cleanDisplayTitle(f.name),
                            fileName = f.name,
                            sizeBytes = f.length(),
                            mimeType = guessMediaMimeType(f.name),
                            modifiedEpochSec = f.lastModified() / 1000L,
                            contentUri = null,
                            localFile = f,
                        )
                    )
                }
            }

            val totalBytes = collected.sumOf { it.sizeBytes.coerceAtLeast(0L) }
            runOnUiThread {
                downloadedItems.clear()
                downloadedItems.addAll(collected)
                downloadsAdapter.notifyDataSetChanged()
                btnTabDownloads.text = if (collected.isEmpty()) {
                    "İndirilenler"
                } else {
                    "İndirilenler (${collected.size})"
                }
                tvDownloadsEmpty.visibility = if (collected.isEmpty()) View.VISIBLE else View.GONE
                val totalLabel = YtLowCore.formatBytesMb(totalBytes).ifEmpty { "0 KB" }
                tvDownloadsSummary.text = if (collected.isEmpty()) {
                    "0 dosya"
                } else {
                    "${collected.size} dosya • $totalLabel"
                }
            }
        }
    }

    private fun resolveItemUri(item: DownloadedMediaItem): Uri? {
        item.contentUri?.let { return it }
        val file = item.localFile ?: return null
        return FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
    }

    private fun openDownloadedItem(item: DownloadedMediaItem) {
        val uri = resolveItemUri(item) ?: return
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Bu dosyayı açacak oynatıcı bulunamadı.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareDownloadedItem(item: DownloadedMediaItem) {
        val uri = resolveItemUri(item) ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = item.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(intent, "Paylaş"))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Paylaşım uygulaması bulunamadı.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmDeleteDownloadedItem(item: DownloadedMediaItem) {
        AlertDialog.Builder(this)
            .setTitle("Dosyayı sil?")
            .setMessage(item.displayTitle)
            .setPositiveButton("Sil") { _, _ ->
                ioExecutor.execute {
                    val deleted = try {
                        when {
                            item.contentUri != null -> contentResolver.delete(item.contentUri, null, null) > 0
                            item.localFile != null -> item.localFile.delete()
                            else -> false
                        }
                    } catch (_: Exception) {
                        false
                    }
                    runOnUiThread {
                        if (deleted) {
                            Toast.makeText(this, "Silindi.", Toast.LENGTH_SHORT).show()
                            loadDownloadedFiles()
                        } else {
                            Toast.makeText(this, "Dosya silinemedi.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun openDownloadsFolder() {
        val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Dosya konumu: Downloads/ytlow", Toast.LENGTH_LONG).show()
        }
    }

    private fun guessMediaMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "m4a" -> "audio/mp4"
            "opus", "ogg" -> "audio/ogg"
            "mp3" -> "audio/mpeg"
            else -> URLConnection.guessContentTypeFromName(fileName) ?: "video/*"
        }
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

    private fun fetchInnerTubePlayerJson(videoId: String): String {
        val payload = JSONObject().apply {
            put("videoId", videoId)
            put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject().apply {
                        put("clientName", "ANDROID")
                        put("clientVersion", "20.10.38")
                        put("hl", "tr")
                        put("gl", "TR")
                    }
                )
            )
        }.toString()
        val conn = (URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty(
                "User-Agent",
                "com.google.android.youtube/20.10.38 (Linux; U; Android 14)"
            )
        }
        try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) {
                throw IOException("InnerTube HTTP ${conn.responseCode}")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchOEmbedJson(videoId: String): String {
        val urlStr = "https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v=$videoId&format=json"
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 6000
            setRequestProperty("User-Agent", "YtLow-Android/${BuildConfig.VERSION_NAME}")
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IOException("oEmbed HTTP ${conn.responseCode}")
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
        btnBannerUpdate.isEnabled = !busy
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

    private class DownloadedFileAdapter(
        context: Context,
        items: List<DownloadedMediaItem>,
        private val onShare: (DownloadedMediaItem) -> Unit,
        private val onDelete: (DownloadedMediaItem) -> Unit,
    ) : ArrayAdapter<DownloadedMediaItem>(context, 0, items) {

        private val dateFormat = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context)
                .inflate(R.layout.item_downloaded_file, parent, false)
            val item = getItem(position)
            val titleView = view.findViewById<TextView>(R.id.tvDlTitle)
            val metaView = view.findViewById<TextView>(R.id.tvDlMeta)
            val shareBtn = view.findViewById<Button>(R.id.btnDlShare)
            val deleteBtn = view.findViewById<Button>(R.id.btnDlDelete)

            if (item != null) {
                titleView.text = item.displayTitle
                val sizeLabel = YtLowCore.formatBytesMb(item.sizeBytes).ifEmpty { "0 KB" }
                val ext = item.fileName.substringAfterLast('.', "").uppercase(Locale.ROOT)
                val whenStr = if (item.modifiedEpochSec > 0) {
                    dateFormat.format(Date(item.modifiedEpochSec * 1000L))
                } else {
                    ""
                }
                metaView.text = listOf(sizeLabel, ext, whenStr)
                    .filter { it.isNotEmpty() }
                    .joinToString(" • ")
                shareBtn.setOnClickListener { onShare(item) }
                deleteBtn.setOnClickListener { onDelete(item) }
            }
            return view
        }
    }

    companion object {
        private const val REQ_WRITE_STORAGE = 1001
        private const val SESSION_REQ_CODE = 1002
        private const val MENU_APP_UPDATE = 1
        private const val MENU_ENGINE_UPDATE = 2
        private const val MENU_OPEN_RELEASES = 3
        private const val PREFS_NAME = "ytlow_prefs"
        private const val KEY_YTDLP_UPDATED_ONCE = "ytdlp_updated_once"
        private const val KEY_HIDE_MP4_INFO = "hide_mp4_info"
        private const val GITHUB_LATEST_RELEASE_API =
            "https://api.github.com/repos/shiny-apricot/ytlow-android/releases/latest"
        private const val GITHUB_LATEST_RELEASE_PAGE =
            "https://github.com/shiny-apricot/ytlow-android/releases/latest"
    }
}
