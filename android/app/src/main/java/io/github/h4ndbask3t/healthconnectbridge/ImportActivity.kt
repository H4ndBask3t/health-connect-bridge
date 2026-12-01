package io.github.h4ndbask3t.healthconnectbridge

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Translucent importer for one-tap links, the share sheet (text/plain, application/json) and the
 * explicit IMPORT intent. Validates everything (see [ImportRequest], [Payload]); programmatic imports
 * follow the user's [ImportPolicy] (default: ask every time).
 */
class ImportActivity : ComponentActivity() {

    private var days: List<Day> = emptyList()
    private lateinit var askPerm: ActivityResultLauncher<Set<String>>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        askPerm = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { g ->
            if (days.isNotEmpty() && g.containsAll(HcWriter.PERMS)) write() else done(false, "Permission not granted, nothing written.", 0)
        }
        if (savedInstanceState != null) return   // recreated mid-permission-flow; wait for the result
        lifecycleScope.launch { start() }
    }

    private suspend fun start() {
        val i = intent
        val req = try {
            withContext(Dispatchers.IO) {
                ImportRequest.extract(
                    packageName, i?.action, i?.dataString,
                    extras = mapOf(
                        ImportRequest.EXTRA_JSON to i?.getStringExtra(ImportRequest.EXTRA_JSON),
                        ImportRequest.EXTRA_TEXT to i?.getStringExtra(Intent.EXTRA_TEXT),
                    ),
                    streamUri = streamUri(i)?.toString(),
                    readUri = { u -> readContent(Uri.parse(u)) },
                )
            }
        } catch (e: Exception) { return done(false, problem(e), 0) }

        if (req.origin == ImportRequest.Origin.API && Prefs.importPolicy(this) == ImportPolicy.BLOCK)
            return done(false, "Imports from other apps are turned off in settings.", 0)

        days = try { Payload.fromText(req.text) } catch (e: Exception) { return done(false, problem(e), 0) }

        when (HcWriter.sdkStatus(this)) {
            HealthConnectClient.SDK_AVAILABLE -> Unit
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> return done(false, "Health Connect needs an update (Play Store / system update).", 0)
            else -> return done(false, "Health Connect is not available on this phone.", 0)
        }

        val confirm = when (req.origin) {
            ImportRequest.Origin.API -> Prefs.importPolicy(this) == ImportPolicy.ASK
            else -> Prefs.reviewFirst(this)
        }
        if (confirm) ask(req.origin) else proceed()
    }

    private fun ask(origin: ImportRequest.Origin) {
        val from = callerLabel()
        val msg = (if (origin == ImportRequest.Origin.API) "Another app${from?.let { " ($it)" } ?: ""} wants to write:\n\n" else "") +
            ImportRequest.summary(days)
        AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("Write to Health Connect?")
            .setMessage(msg)
            .setPositiveButton("Write") { _, _ -> proceed() }
            .setNegativeButton("Cancel") { _, _ -> done(false, "Cancelled", 0, cancelled = true) }
            .setOnCancelListener { done(false, "Cancelled", 0, cancelled = true) }
            .show()
    }

    private fun proceed() = lifecycleScope.launch {
        val ok = runCatching { HcWriter.granted(this@ImportActivity) }.getOrDefault(false)
        if (ok) write() else askPerm.launch(HcWriter.PERMS)
    }

    private fun write() = lifecycleScope.launch {
        val ctx = this@ImportActivity
        val (todo, upToDate) = ImportRequest.newer(days) { Prefs.writtenVersion(ctx, it) }
        var meals = 0
        val result = runCatching {
            for (d in todo) {
                meals += HcWriter.write(ctx, d)
                Prefs.setWrittenVersion(ctx, d.date.toString(), d.version)
            }
        }
        val msg = buildString {
            if (todo.isNotEmpty()) append("Logged ${todo.size} day(s), $meals meals:\n${ImportRequest.summary(todo)}")
            if (upToDate.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append("Already up to date (same or older v): ${upToDate.joinToString { it.date.toString() }}")
            }
            result.exceptionOrNull()?.let { append("\nWrite failed: ${it.javaClass.simpleName}: ${it.message ?: ""}") }
        }
        if (result.isSuccess) Prefs.setLastProblems(ctx, null)
        done(result.isSuccess, msg, todo.size)
    }

    private fun problem(e: Exception): String {
        val text = when (e) {
            is ValidationException -> "Not imported, the data doesn't match the format:\n• " + e.issues.take(6).joinToString("\n• ")
            is SecurityException -> "Not imported: no permission to read that file (the sending app must grant read access)."
            else -> "Not imported: ${e.javaClass.simpleName}: ${e.message}"
        }
        Prefs.setLastProblems(this, text)
        return text
    }

    private fun done(ok: Boolean, msg: String, written: Int, cancelled: Boolean = false) {
        setResult(if (ok) Activity.RESULT_OK else Activity.RESULT_CANCELED, Intent()
            .putExtra(ImportRequest.RESULT_STATUS, if (ok) "ok" else if (cancelled) "cancelled" else "error")
            .putExtra(ImportRequest.RESULT_MESSAGE, msg)
            .putExtra(ImportRequest.RESULT_WRITTEN, written))
        Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()
        finish()
    }

    private fun callerLabel(): String? = callingPackage ?: referrer?.takeIf { it.scheme == "android-app" }?.host

    @Suppress("DEPRECATION")
    private fun streamUri(i: Intent?): Uri? = i?.let {
        if (Build.VERSION.SDK_INT >= 33) it.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else it.getParcelableExtra(Intent.EXTRA_STREAM)
    }

    private fun readContent(uri: Uri): String {
        val s = contentResolver.openInputStream(uri) ?: throw ValidationException(listOf("can't open the shared file"))
        return try { Http.readCapped(s) } catch (e: java.io.IOException) { throw ValidationException(listOf("shared file is larger than 1 MB")) }
    }
}
