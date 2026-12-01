package io.github.h4ndbask3t.healthconnectbridge

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.provider.DocumentsContract
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Toast
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings + status: Health Connect permission, inbox sources (OneDrive / Google Drive / local folder /
 * Dropbox / web URL, one or several), sync interval, battery exemption, last sync status and problems,
 * "Sync now", and how links, the share sheet and other apps' IMPORT intents are handled.
 */
class SetupActivity : ComponentActivity() {

    private lateinit var col: LinearLayout
    private lateinit var hcStatus: TextView
    private lateinit var msStatus: TextView
    private lateinit var syncStatus: TextView
    private lateinit var batteryStatus: TextView
    private lateinit var askPerm: ActivityResultLauncher<Set<String>>
    private lateinit var askNotif: ActivityResultLauncher<String>
    private lateinit var gdStatus: TextView
    private lateinit var localStatus: TextView
    private lateinit var dbStatus: TextView
    private lateinit var urlStatus: TextView
    private lateinit var problemsView: TextView
    private lateinit var googleConsent: ActivityResultLauncher<IntentSenderRequest>
    private lateinit var pickTree: ActivityResultLauncher<Uri?>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        askPerm = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { refresh() }
        askNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
        googleConsent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
            lifecycleScope.launch {
                val token = runCatching { GoogleAuth.resultFromIntent(this@SetupActivity, res.data).accessToken }.getOrNull()
                if (token == null) { gdStatus.text = "Google Drive not connected (cancelled or denied)."; return@launch }
                googleConnected(token)
            }
        }
        pickTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@registerForActivityResult
            // Persist read access across reboots; release any previously chosen folder.
            Prefs.localTree(this)?.let { old ->
                if (old != uri.toString()) runCatching {
                    contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            Prefs.setLocalTree(this, uri.toString())
            setActive(SourceConfig.toggle(Prefs.activeSources(this), SourceId.LOCAL, true, Prefs.multipleSources(this)))
            SyncWorker.syncNow(this)
        }
        SyncWorker.schedule(this)      // idempotent (UPDATE); also drops a legacy job name after an upgrade
        render(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        render(intent)
    }

    override fun onResume() {
        super.onResume()
        if (::col.isInitialized) refresh()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun text(s: String, size: Float = 16f) = TextView(this).apply {
        text = s; textSize = size; setPadding(0, dp(6), 0, dp(6))
    }
    private fun header(s: String) = text(s, 19f).apply { setPadding(0, dp(18), 0, dp(4)) }
    private fun button(s: String, onClick: (View) -> Unit) = Button(this).apply { text = s; setOnClickListener(onClick) }

    @Suppress("DEPRECATION")
    private fun versionName(): String = packageManager.getPackageInfo(packageName, 0).versionName ?: "?"

    private fun render(i: Intent?) {
        col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        col.addView(text(getString(R.string.app_name), 22f))
        col.addView(text("Version ${versionName()}", 13f))

        problemsView = text("", 13f).apply { setTextColor(0xFFB00020.toInt()) }
        col.addView(problemsView)

        col.addView(header("1. Health Connect"))
        hcStatus = text("Checking…"); col.addView(hcStatus)
        col.addView(button("Grant nutrition write permission") { askPerm.launch(HcWriter.PERMS) })

        col.addView(header("2. Inbox sources"))
        col.addView(text("Where your AI agent's daily YYYY-MM-DD.json files are read from (format: spec/SPEC.md). Links, the share sheet and the IMPORT intent below always work too.", 13f))
        val multi = Prefs.multipleSources(this)
        col.addView(Switch(this).apply {
            text = "Use several sources at once (newest \"v\" per day wins)"
            isChecked = multi
            setOnCheckedChangeListener { _, v ->
                Prefs.setMultipleSources(this@SetupActivity, v)
                setActive(SourceConfig.applyMultiple(Prefs.activeSources(this@SetupActivity), v))
            }
        })
        val active = Prefs.activeSources(this)
        fun sourceToggle(id: SourceId, title: String) = (if (multi) CheckBox(this) else RadioButton(this)).apply {
            text = title; textSize = 17f; isChecked = id in active
            setOnClickListener { v ->
                val on = (v as android.widget.CompoundButton).isChecked
                setActive(SourceConfig.toggle(Prefs.activeSources(this@SetupActivity), id, on || !multi, multi))
            }
        }

        // --- OneDrive ---
        col.addView(sourceToggle(SourceId.ONEDRIVE, "OneDrive (personal Microsoft account)"))
        col.addView(text("Folder (from the OneDrive root):", 13f))
        val odPath = EditText(this).apply { textSize = 13f; isSingleLine = true; setText(Prefs.oneDrivePath(this@SetupActivity)) }
        col.addView(odPath)
        col.addView(button("Save OneDrive folder") {
            Prefs.setOneDrivePath(this, odPath.text.toString()); odPath.setText(Prefs.oneDrivePath(this)); toast("Saved")
        })
        col.addView(text("App registration: the Application (client) ID of your Entra app (personal Microsoft accounts). " +
            (if (Auth.DEFAULT_CLIENT_ID.isNotEmpty()) "This build has a default; clear the field and Save to restore it." else "See docs/setup/microsoft.md."), 13f))
        val idField = EditText(this).apply {
            hint = "Application (client) ID, e.g. 1234abcd-…"; textSize = 13f; isSingleLine = true
            setText(Auth.clientId(this@SetupActivity))
        }
        col.addView(idField)
        col.addView(button("Save client ID") {
            lifecycleScope.launch {
                val ok = Auth.setClientId(this@SetupActivity, idField.text.toString())
                msStatus.text = if (!ok) "That isn't a valid client ID (expected a GUID like 1234abcd-12ab-34cd-56ef-1234567890ab)."
                    else { idField.setText(Auth.clientId(this@SetupActivity)); "Client ID saved. Now tap Sign in." }
            }
        })
        msStatus = text("Checking…"); col.addView(msStatus)
        col.addView(button("Sign in with Microsoft (personal)") { b ->
            if (!Auth.hasClientId(this)) { msStatus.text = "⚠ Enter and save your client ID first."; return@button }
            b.isEnabled = false
            lifecycleScope.launch {
                msStatus.text = runCatching { "Signed in: ${Auth.signIn(this@SetupActivity)}" }
                    .onSuccess { SyncWorker.schedule(this@SetupActivity); SyncWorker.syncNow(this@SetupActivity) }
                    .getOrElse { "Sign-in failed: ${it.message}" }
                b.isEnabled = true
            }
        })
        col.addView(button("Sign out of Microsoft") {
            lifecycleScope.launch { Auth.signOut(this@SetupActivity); refresh() }
        })

        // --- Google Drive ---
        col.addView(sourceToggle(SourceId.GDRIVE, "Google Drive"))
        col.addView(text("Folder path in My Drive (e.g. ${Config.GDRIVE_INBOX_PATH}), or id:<folderId>, or a folder link:", 13f))
        val gdPath = EditText(this).apply { textSize = 13f; isSingleLine = true; setText(Prefs.driveFolder(this@SetupActivity)) }
        col.addView(gdPath)
        col.addView(button("Save Drive folder") {
            Prefs.setDriveFolder(this, gdPath.text.toString()); gdPath.setText(Prefs.driveFolder(this)); toast("Saved")
        })
        gdStatus = text("Checking…"); col.addView(gdStatus)
        col.addView(button("Connect Google Drive (read-only)") { connectGoogle() })
        col.addView(button("Disconnect Google Drive") {
            lifecycleScope.launch { GoogleAuth.disconnect(this@SetupActivity); refresh() }
        })

        // --- Local folder ---
        col.addView(sourceToggle(SourceId.LOCAL, "Local folder on this phone"))
        col.addView(text("Any folder: Download/…, internal storage, SD card, or one kept in sync by Syncthing, FolderSync, Autosync, etc.", 13f))
        localStatus = text("Checking…"); col.addView(localStatus)
        col.addView(button("Choose folder…") { runCatching { pickTree.launch(null) }.onFailure { toast("No folder picker: ${it.message}") } })

        // --- Dropbox ---
        col.addView(sourceToggle(SourceId.DROPBOX, "Dropbox"))
        col.addView(text("Folder (from the Dropbox root, e.g. ${Config.DROPBOX_INBOX_PATH}):", 13f))
        val dbPath = EditText(this).apply { textSize = 13f; isSingleLine = true; setText(Prefs.dropboxPath(this@SetupActivity)) }
        col.addView(dbPath)
        col.addView(button("Save Dropbox folder") {
            Prefs.setDropboxPath(this, dbPath.text.toString()); dbPath.setText(Prefs.dropboxPath(this)); toast("Saved")
        })
        dbStatus = text("Checking…"); col.addView(dbStatus)
        col.addView(button("Connect Dropbox (read-only)") {
            runCatching { DropboxAuth.start(this) }.onFailure { dbStatus.text = it.message }
        })
        col.addView(button("Disconnect Dropbox") {
            lifecycleScope.launch { DropboxAuth.disconnect(this@SetupActivity); refresh() }
        })

        // --- Web URL ---
        col.addView(sourceToggle(SourceId.URL, "Web URL (HTTPS)"))
        col.addView(text("A URL that returns a day or a bundle of days as JSON. Put {date} in it to fetch " +
            "YYYY-MM-DD.json-style URLs for the last ${Config.URL_TEMPLATE_DAYS} days.", 13f))
        val urlField = EditText(this).apply {
            textSize = 13f; isSingleLine = true; hint = "https://example.com/health/{date}.json"
            setText(Prefs.webUrl(this@SetupActivity).orEmpty())
        }
        col.addView(urlField)
        val bearerField = EditText(this).apply {
            textSize = 13f; isSingleLine = true
            hint = if (SecureStore.has(this@SetupActivity, Prefs.URL_BEARER)) "Bearer token saved (type to replace)" else "Optional bearer token"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        col.addView(bearerField)
        col.addView(button("Save URL") {
            val u = urlField.text.toString().trim()
            val bad = if (u.isEmpty()) null else WebUrl.problem(u)
            if (bad != null) { urlStatus.text = "⚠ $bad"; return@button }
            Prefs.setWebUrl(this, u)
            bearerField.text.toString().takeIf { it.isNotBlank() }?.let { SecureStore.put(this, Prefs.URL_BEARER, it.trim()) }
            bearerField.setText("")
            if (u.isNotEmpty()) setActive(SourceConfig.toggle(Prefs.activeSources(this), SourceId.URL, true, Prefs.multipleSources(this)))
            else refresh()
            SyncWorker.syncNow(this)
        })
        col.addView(button("Remove bearer token") { SecureStore.remove(this, Prefs.URL_BEARER); render(intent) })
        urlStatus = text("Checking…"); col.addView(urlStatus)

        col.addView(header("3. Background sync"))
        col.addView(RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            val current = Prefs.intervalHours(this@SetupActivity)
            Config.INTERVAL_CHOICES_HOURS.forEach { h ->
                addView(RadioButton(this@SetupActivity).apply {
                    id = View.generateViewId(); text = "Every ${h}h"; isChecked = h == current
                    setOnClickListener {
                        Prefs.setIntervalHours(this@SetupActivity, h)
                        SyncWorker.schedule(this@SetupActivity)
                    }
                })
            }
        })
        syncStatus = text(""); col.addView(syncStatus)
        col.addView(button("Sync now") { SyncWorker.syncNow(this); syncStatus.text = "Sync queued…" })
        batteryStatus = text(""); col.addView(batteryStatus)
        col.addView(button("Allow unrestricted battery (recommended)") { requestBatteryExemption() })
        if (Build.VERSION.SDK_INT >= 33) {
            col.addView(button("Allow sync notifications") { askNotif.launch(Manifest.permission.POST_NOTIFICATIONS) })
        }

        col.addView(header("4. Links, share sheet and other apps"))
        col.addView(text("Tapping a ${Config.LINK_SCHEME}://import?d=… link, or sharing JSON/text to this app, writes immediately.", 13f))
        col.addView(Switch(this).apply {
            text = "Confirm links and shares before writing"
            isChecked = Prefs.reviewFirst(this@SetupActivity)
            setOnCheckedChangeListener { _, v -> Prefs.setReviewFirst(this@SetupActivity, v) }
        })
        col.addView(text("Other apps (automation tools, terminal, AI apps) can send data with the intent action\n" +
            "${ImportRequest.importAction(packageName)}  (docs/intent-api.md).", 13f).apply { setTextIsSelectable(true) })
        col.addView(RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            val current = Prefs.importPolicy(this@SetupActivity)
            listOf(ImportPolicy.ASK to "Ask me every time (recommended)", ImportPolicy.ALLOW to "Always allow without asking",
                ImportPolicy.BLOCK to "Block imports from other apps").forEach { (pol, label) ->
                addView(RadioButton(this@SetupActivity).apply {
                    id = View.generateViewId(); text = label; isChecked = pol == current
                    setOnClickListener { Prefs.setImportPolicy(this@SetupActivity, pol) }
                })
            }
        })

        setContentView(ScrollView(this).apply { addView(col) })
        refresh()
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    /** Saves the active source set, re-applies the schedule (network constraint may change) and redraws. */
    private fun setActive(s: Set<SourceId>) {
        Prefs.setActiveSources(this, s)
        SyncWorker.schedule(this)
        render(intent)
    }

    private fun connectGoogle() {
        gdStatus.text = "Connecting…"
        lifecycleScope.launch {
            runCatching { GoogleAuth.authorize(this@SetupActivity) }.onSuccess { r ->
                val pi = r.pendingIntent
                if (r.hasResolution() && pi != null) googleConsent.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                else r.accessToken?.let { googleConnected(it) } ?: run { gdStatus.text = "Google returned no token." }
            }.onFailure {
                gdStatus.text = "Google authorization failed: ${it.message}\n(Status 10 / DEVELOPER_ERROR = the Google Cloud Android " +
                    "OAuth client for $packageName + this app's SHA-1 is missing. See docs/setup/google.md.)"
            }
        }
    }

    private suspend fun googleConnected(token: String) {
        val email = withContext(Dispatchers.IO) { Drive(token).userEmail() }
        Prefs.setGoogleAccount(this, email ?: "connected")
        setActive(SourceConfig.toggle(Prefs.activeSources(this), SourceId.GDRIVE, true, Prefs.multipleSources(this)))
        SyncWorker.syncNow(this)
    }

    @SuppressLint("BatteryLife")   // sideloaded personal app; Play policy doesn't apply
    private fun requestBatteryExemption() {
        val pm = getSystemService(PowerManager::class.java)
        val intent = if (!pm.isIgnoringBatteryOptimizations(packageName))
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        runCatching { startActivity(intent) }
            .onFailure { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
    }

    private fun refresh() {
        lifecycleScope.launch {
            hcStatus.text = when (val s = HcWriter.sdkStatus(this@SetupActivity)) {
                HealthConnectClient.SDK_AVAILABLE ->
                    if (runCatching { HcWriter.granted(this@SetupActivity) }.getOrDefault(false))
                        "✓ Nutrition write permission granted"
                    else "Needed (one time): tap the button below."
                HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "Health Connect needs an update."
                else -> "Health Connect is not available (status $s)."
            }
            msStatus.text = if (!Auth.hasClientId(this@SetupActivity))
                "⚠ Setup needed: enter your Entra client ID above, tap Save, then Sign in."
            else Auth.accountName(this@SetupActivity)?.let { "✓ Signed in: $it" } ?: "Not signed in."
            gdStatus.text = Prefs.googleAccount(this@SetupActivity)?.let { "✓ Connected: $it" } ?: "Not connected."
            localStatus.text = Prefs.localTree(this@SetupActivity)?.let { t ->
                val uri = Uri.parse(t)
                val ok = contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
                val name = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrDefault(t)
                if (ok) "✓ Folder: $name" else "⚠ Access to $name was lost. Choose the folder again."
            } ?: "No folder chosen."
            dbStatus.text = when {
                !DropboxAuth.isConfigured() -> "Not available in this build (no Dropbox app key, see docs/setup/dropbox.md)."
                DropboxAuth.isConnected(this@SetupActivity) -> "✓ Connected"
                else -> "Not connected."
            }
            urlStatus.text = Prefs.webUrl(this@SetupActivity)?.let { u ->
                "✓ URL set" + if (SecureStore.has(this@SetupActivity, Prefs.URL_BEARER)) " · bearer token saved (encrypted)" else ""
            } ?: "No URL set."
            problemsView.text = Prefs.lastProblems(this@SetupActivity)?.let { "⚠ Last data problems:\n$it" }.orEmpty()
            problemsView.visibility = if (problemsView.text.isEmpty()) View.GONE else View.VISIBLE
            syncStatus.text = "Active: ${Prefs.activeSources(this@SetupActivity).joinToString { it.label }.ifEmpty { "none (links only)" }}\n" +
                "Last sync: ${Prefs.lastStatus(this@SetupActivity)}"
            val ignoring = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
            batteryStatus.text = if (ignoring) "✓ Battery: unrestricted" else "Battery: optimized (sync may be delayed or stopped)"
        }
    }
}
