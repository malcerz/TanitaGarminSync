package pl.tanitagarmin.sync

import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textfield.TextInputEditText
import android.content.res.Configuration
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.Switch
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import android.widget.Toast
import android.content.res.ColorStateList
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import pl.tanitagarmin.sync.garmin.GarminAuthClient
import pl.tanitagarmin.sync.garmin.GarminClient
import pl.tanitagarmin.sync.storage.MeasurementStore
import pl.tanitagarmin.sync.storage.SecurePrefs
import pl.tanitagarmin.sync.storage.SyncPrefs
import pl.tanitagarmin.sync.sync.AutoSyncManager
import pl.tanitagarmin.sync.tanita.Measurement
import pl.tanitagarmin.sync.tanita.MyTanitaClient
import pl.tanitagarmin.sync.tanita.ParseResult
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var email: EditText
    private lateinit var password: EditText
    private lateinit var remember: CheckBox
    private lateinit var autoSync: CompoundButton
    private var safeUi = false
    private var startupReport: String? = null
    private var startupComplete = false
    private lateinit var autoStatus: TextView
    private lateinit var syncButton: Button
    private lateinit var progress: ProgressBar
    private lateinit var status: TextView
    private lateinit var latestCard: LinearLayout
    private lateinit var latestText: LinearLayout
    private lateinit var updater: ReleaseUpdater
    private lateinit var updateStatus: TextView
    private lateinit var updateButton: Button

    private lateinit var garminStatus: TextView
    private lateinit var garminLoginButton: Button
    private lateinit var garminSendButton: Button
    private lateinit var garminLogoutButton: Button

    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var securePrefs: SecurePrefs
    private lateinit var syncPrefs: SyncPrefs
    private lateinit var store: MeasurementStore
    private lateinit var garminAuth: GarminAuthClient
    private var latestMeasurement: Measurement? = null
    private var suppressAutoListener = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            securePrefs = SecurePrefs(this)
            syncPrefs = SyncPrefs(this)
            store = MeasurementStore(this)
            garminAuth = GarminAuthClient(this)
            WindowCompat.setDecorFitsSystemWindows(window, false)
            try {
                setContentView(buildUi())
            } catch (e: Exception) {
                recordStartupFailure("Material UI", e)
                safeUi = true
                setContentView(buildUi())
            }

            securePrefs.loadCredentials()?.let {
                email.setText(it.email)
                password.setText(it.password)
                remember.isChecked = true
            }
            suppressAutoListener = true
            autoSync.isChecked = if (syncPrefs.configured) syncPrefs.autoEnabled else true
            suppressAutoListener = false
            store.load()?.let { showMeasurements(it, "Dane zapisane lokalnie") }
            refreshGarminUi()
            refreshAutoUi()
            runCatching { ensureAutoScheduled(runNow = false) }.onFailure {
                Log.e("TanitaStartup", "WorkManager scheduling failed", it)
                refreshAutoUi("Nie udało się zaplanować synchronizacji: ${it.javaClass.simpleName}")
            }

            updater = ReleaseUpdater(this) { message -> updateStatus.text = message }
            startupComplete = true
            // The updater must not interrupt first frame or prevent the main screen opening.
            window.decorView.post {
                if (!isFinishing && !isDestroyed) runCatching { updater.check(manual = false) }
                    .onFailure { Log.e("TanitaStartup", "Update check", it) }
            }
        } catch (e: Exception) {
            recordStartupFailure("Startup", e)
            showStartupError()
        }
    }

    private fun recordStartupFailure(stage: String, e: Throwable) {
        Log.e("TanitaStartup", stage, e)
        startupReport = stage + "\n" + e.stackTraceToString()
    }

    private fun copyStartupReport() {
        val report = startupReport ?: return
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("TanitaGarminSync crash", report))
        Toast.makeText(this, "Skopiowano raport błędu", Toast.LENGTH_SHORT).show()
    }

    private fun showStartupError() {
        WindowCompat.setDecorFitsSystemWindows(window, true)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(20))
        }
        root.addView(TextView(this).apply {
            text = "Tanita Garmin Sync — błąd uruchomienia"
            textSize = 22f
        })
        root.addView(TextView(this).apply {
            text = startupReport?.lineSequence()?.take(4)?.joinToString("\n").orEmpty()
            textSize = 14f
        })
        root.addView(Button(this).apply {
            text = "Kopiuj raport błędu"
            setOnClickListener { copyStartupReport() }
        })
        root.addView(Button(this).apply {
            text = "Spróbuj ponownie"
            setOnClickListener { recreate() }
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        if (startupComplete && ::autoStatus.isInitialized) {
            refreshAutoUi()
            store.load()?.let { result ->
                if (result.latest?.fingerprint() != latestMeasurement?.fingerprint()) showMeasurements(result, "Dane zapisane lokalnie")
            }
            refreshGarminUi()
        }
        if (startupComplete && ::updater.isInitialized) updater.resume()
    }

    override fun onDestroy() {
        if (::updater.isInitialized) updater.close()
        executor.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Legacy Activity result API is sufficient for this small no-AndroidX Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_GARMIN_LOGIN) {
            refreshGarminUi()
            if (resultCode == RESULT_OK) {
                garminStatus.text = "Garmin Connect: zalogowano."
                ensureAutoScheduled(runNow = true)
            }
        }
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(com.google.android.material.R.attr.colorSurface))
        }
        ViewCompat.setOnApplyWindowInsetsListener(screen) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, screen).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        val holder = android.widget.FrameLayout(this)
        scroll.addView(holder, android.widget.FrameLayout.LayoutParams(-1, -2))
        holder.addView(root, android.widget.FrameLayout.LayoutParams(
            minOf(resources.displayMetrics.widthPixels, dp(720)), -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ))
        holder.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            if (r-l != oldR-oldL && r-l > 0) {
                val params = root.layoutParams
                params.width = minOf(r-l, dp(720))
                root.layoutParams = params
            }
        }
        screen.addView(scroll, LinearLayout.LayoutParams(-1, -1))
        root.addView(TextView(this).apply {
            text = "Tanita Garmin Sync"
            textSize = 29f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
        })
        root.addView(body("MyTANITA  →  Garmin Connect", 15f).apply {
            setPadding(0, dp(4), 0, dp(16))
        })

        if (safeUi) {
            root.addView(body("Tryb awaryjny interfejsu — błąd Material UI", 14f))
            root.addView(action("Kopiuj raport błędu") { copyStartupReport() }, matchWrap())
        }
        val sync = section(root, "Synchronizacja")
        autoStatus = body("", 13f)
        sync.addView(autoStatus, matchWrap())
        garminStatus = body("", 14f).apply { setPadding(0, dp(10), 0, dp(6)) }
        sync.addView(garminStatus, matchWrap())
        syncButton = action("Pobierz pomiary z MyTANITA") { startSync() }
        sync.addView(syncButton, matchWrap())
        garminSendButton = action("Wyślij ostatni pomiar do Garmin") { syncLatestNow() }
        sync.addView(garminSendButton, matchWrap())
        progress = ProgressBar(this).apply { visibility = View.GONE; isIndeterminate = true }
        sync.addView(progress, LinearLayout.LayoutParams(dp(36), dp(36)).apply {
            gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(8)
        })
        status = body("Gotowe do połączenia z MyTANITA.", 13f).apply {
            setPadding(0, dp(8), 0, 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        sync.addView(status, matchWrap())

        latestCard = section(root, "Ostatni pomiar")
        latestText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        latestCard.addView(latestText, matchWrap())
        renderMeasurement(null)

        val settings = section(root, "Ustawienia")
        autoSync = (if (safeUi) Switch(this) else MaterialSwitch(this)).apply {
            text = "Automatyczna synchronizacja"
            minHeight = dp(48)
            setOnCheckedChangeListener { _, checked ->
                if (suppressAutoListener) return@setOnCheckedChangeListener
                if (checked) {
                    val mail = email.text.toString().trim()
                    val pass = password.text.toString()
                    if (mail.isNotBlank() && pass.isNotBlank()) {
                        securePrefs.saveCredentials(mail, pass)
                        remember.isChecked = true
                    }
                    AutoSyncManager.enable(this@MainActivity, runNow = garminAuth.isAuthenticated())
                } else AutoSyncManager.disable(this@MainActivity)
                refreshAutoUi()
            }
        }
        settings.addView(autoSync, matchWrap())
        settings.addView(body("Co 6 godzin; kontrola braków z ostatnich 7 dni raz w tygodniu.", 13f))
        val accounts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val accountsToggle = action("Konta i logowanie", outlined = true) {
            accounts.visibility = if (accounts.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        settings.addView(accountsToggle, matchWrap())
        settings.addView(accounts, matchWrap())
        accounts.addView(sectionTitle("MyTANITA"))
        fun field(hint: String, kind: Int, passwordField: Boolean): EditText {
            if (safeUi) {
                return EditText(this).apply {
                    this.hint = hint
                    setSingleLine(true)
                    inputType = kind
                    accounts.addView(this, matchWrap().apply { bottomMargin = dp(8) })
                }
            }
            val wrapper = TextInputLayout(this).apply {
                this.hint = hint
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            }
            val edit = TextInputEditText(wrapper.context).apply {
                setSingleLine(true)
                inputType = kind
            }
            wrapper.addView(edit, matchWrap())
            if (passwordField) wrapper.endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
            accounts.addView(wrapper, matchWrap().apply { bottomMargin = dp(8) })
            return edit
        }
        email = field("E-mail MyTANITA", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, false)
        password = field("Hasło MyTANITA", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, true)
        remember = (if (safeUi) CheckBox(this) else com.google.android.material.checkbox.MaterialCheckBox(this)).apply {
            text = "Zapamiętaj dane na tym telefonie"
            minHeight = dp(48)
        }
        accounts.addView(remember, matchWrap())
        accounts.addView(sectionTitle("Garmin Connect"))
        garminLoginButton = action("Zaloguj do Garmin Connect") {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(this, GarminLoginActivity::class.java), REQ_GARMIN_LOGIN)
        }
        accounts.addView(garminLoginButton, matchWrap())
        garminLogoutButton = action("Wyloguj Garmin", outlined = true) {
            android.app.AlertDialog.Builder(this).setTitle("Wylogować Garmin?")
                .setMessage("Automatyczna synchronizacja będzie czekać na ponowne logowanie.")
                .setNegativeButton("Anuluj", null)
                .setPositiveButton("Wyloguj") { _, _ ->
                    garminAuth.logout()
                    refreshGarminUi()
                    refreshAutoUi()
                }.show()
        }
        accounts.addView(garminLogoutButton, matchWrap())
        if (securePrefs.loadCredentials() == null || !garminAuth.isAuthenticated()) accounts.visibility = View.VISIBLE

        val about = section(root, "Aktualizacje")
        updateStatus = body("Wersja " + packageManager.getPackageInfo(packageName, 0).versionName, 14f)
        about.addView(updateStatus, matchWrap())
        updateButton = action("Sprawdź aktualizacje", outlined = true) { updater.check(manual = true) }
        about.addView(updateButton, matchWrap())
        about.addView(body("Aktualizacje z oficjalnych wydań GitHub. Instalacja wymaga potwierdzenia Androida.", 12f))
        return screen
    }

    private fun color(attr: Int) = MaterialColors.getColor(this, attr, Color.GRAY)
    private fun body(value: String, size: Float) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color(com.google.android.material.R.attr.colorOnSurfaceVariant))
    }
    private fun section(parent: LinearLayout, title: String): LinearLayout {
        if (safeUi) {
            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(16))
                background = GradientDrawable().apply {
                    setColor(color(com.google.android.material.R.attr.colorSurfaceContainerLow))
                    cornerRadius = dp(24).toFloat()
                }
            }
            content.addView(sectionTitle(title), matchWrap())
            parent.addView(content, matchWrap().apply { bottomMargin = dp(14) })
            return content
        }
        val card = MaterialCardView(this).apply {
            radius = dp(24).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            strokeColor = color(com.google.android.material.R.attr.colorOutlineVariant)
            setCardBackgroundColor(color(com.google.android.material.R.attr.colorSurfaceContainerLow))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        content.addView(sectionTitle(title), matchWrap())
        card.addView(content, android.widget.FrameLayout.LayoutParams(-1, -2))
        parent.addView(card, matchWrap().apply { bottomMargin = dp(14) })
        return content
    }
    private fun action(title: String, outlined: Boolean = false, callback: () -> Unit): Button {
        val button = if (safeUi) Button(this) else MaterialButton(this)
        if (outlined && button is MaterialButton) {
            button.backgroundTintList = ColorStateList.valueOf(color(com.google.android.material.R.attr.colorSurface))
            button.setTextColor(getColor(R.color.tanita_primary))
            button.strokeWidth = dp(1)
            button.strokeColor = ColorStateList.valueOf(color(com.google.android.material.R.attr.colorOutlineVariant))
        }
        return button.apply {
            text = title
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { callback() }
        }
    }

    private fun renderMeasurement(m: Measurement?) {
        latestText.removeAllViews()
        if (m == null) {
            latestText.addView(body("Brak pomiaru. Pobierz dane z MyTANITA.", 14f))
            return
        }
        fun n(v: Double?, decimals: Int = 1): String =
            v?.let { String.format(Locale.forLanguageTag("pl-PL"), "%.${decimals}f", it) } ?: "—"
        fun metric(parent: LinearLayout, label: String, value: String) {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = GradientDrawable().apply {
                    setColor(color(com.google.android.material.R.attr.colorSurfaceContainerHighest))
                    cornerRadius = dp(18).toFloat()
                }
            }
            tile.addView(body(label, 12f))
            tile.addView(TextView(this).apply {
                text = value
                textSize = 21f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
            })
            parent.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginEnd = dp(4); marginStart = dp(4); bottomMargin = dp(8)
            })
        }
        latestText.addView(body(m.date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy  HH:mm")), 13f))
        latestText.addView(TextView(this).apply {
            text = n(m.weightKg, 2) + " kg"
            textSize = 44f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(getColor(R.color.tanita_primary))
            setPadding(0, dp(8), 0, dp(12))
        })
        val data = listOf("Tłuszcz" to (n(m.bodyFatPercent) + " %"), "BMI" to n(m.bmi),
            "Mięśnie" to (n(m.muscleMassKg, 2) + " kg"), "Woda" to (n(m.bodyWaterPercent) + " %"),
            "Tłuszcz trzewny" to n(m.visceralFat, 0), "Masa kostna" to (n(m.boneMassKg, 2) + " kg"),
            "BMR" to (n(m.bmrKcal, 0) + " kcal"), "Wiek metaboliczny" to n(m.metabolicAge, 0),
            "Jakość mięśni" to n(m.muscleQuality, 0), "Typ sylwetki" to n(m.physiqueRating, 0))
        data.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { (label, value) -> metric(row, label, value) }
            latestText.addView(row, matchWrap())
        }
    }

    private fun startSync() {
        val mail = email.text.toString().trim()
        val pass = password.text.toString()
        if (mail.isBlank() || pass.isBlank()) {
            status.text = "Podaj e-mail i hasło MyTANITA."
            return
        }

        if (remember.isChecked || autoSync.isChecked) {
            securePrefs.saveCredentials(mail, pass)
            if (autoSync.isChecked) remember.isChecked = true
        } else {
            securePrefs.clearCredentials()
        }

        setBusy(true, "Łączenie z mytanita.eu i pobieranie CSV…")
        executor.execute {
            try {
                val result = MyTanitaClient().loginAndDownload(mail, pass)
                store.saveCsv(result.csv)
                runOnUiThread {
                    setBusy(false, "")
                    showMeasurements(result.parseResult, "Synchronizacja MyTANITA zakończona")
                    refreshGarminUi()
                    ensureAutoScheduled(runNow = false)
                }
            } catch (e: Exception) {
                runOnUiThread { setBusy(false, "Błąd: ${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }

    private fun syncLatestNow() {
        val latest = latestMeasurement
        if (latest == null) {
            garminStatus.text = "Najpierw pobierz pomiar z MyTANITA."
            return
        }
        if (!garminAuth.isAuthenticated()) {
            garminStatus.text = "Najpierw zaloguj Garmin Connect."
            return
        }
        val fingerprint = latest.fingerprint()
        if (store.sentFingerprints().contains(fingerprint)) {
            garminStatus.text = "Ostatni pomiar jest już w Garmin Connect. Brak duplikatu."
            if (autoSync.isChecked) AutoSyncManager.runNow(this)
            return
        }

        setBusy(true, "Wysyłanie ostatniego pomiaru do Garmin Connect…")
        garminSendButton.isEnabled = false
        executor.execute {
            try {
                val result = GarminClient(this).uploadBodyComposition(latest)
                store.markSent(listOf(fingerprint))
                runOnUiThread {
                    setBusy(false, "")
                    refreshGarminUi()
                    garminStatus.text = "Wysłano do Garmin Connect ✓  HTTP ${result.httpStatus}."
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setBusy(false, "")
                    refreshGarminUi()
                    garminStatus.text = "Błąd Garmin: ${e.message ?: e.javaClass.simpleName}"
                }
            }
        }
    }

    private fun ensureAutoScheduled(runNow: Boolean) {
        if (!autoSync.isChecked) return
        val creds = securePrefs.loadCredentials()
        if (creds == null) {
            refreshAutoUi("Auto-sync czeka na zapisanie danych MyTANITA.")
            return
        }
        AutoSyncManager.enable(this, runNow = runNow && garminAuth.isAuthenticated())
        refreshAutoUi()
    }

    private fun refreshAutoUi(extra: String? = null) {
        val enabled = if (syncPrefs.configured) syncPrefs.autoEnabled else autoSync.isChecked
        if (::autoSync.isInitialized && autoSync.isChecked != enabled && syncPrefs.configured) {
            suppressAutoListener = true
            autoSync.isChecked = enabled
            suppressAutoListener = false
        }
        val base = if (autoSync.isChecked) {
            "Auto: WŁ. • co 6 h • kontrola braków: ostatnie 7 dni co 7 dni"
        } else {
            "Auto: WYŁ."
        }
        autoStatus.text = listOfNotNull(base, extra, syncPrefs.lastRunText()).joinToString("\n")
    }

    private fun showMeasurements(result: ParseResult, prefix: String) {
        val latest = result.latest
        latestMeasurement = latest
        status.text = "$prefix • ${result.uniqueRows} unikalnych pomiarów" +
            if (result.duplicateRows > 0) " • usunięto ${result.duplicateRows} duplikatów" else ""

        renderMeasurement(latest)
    }

    private fun refreshGarminUi() {
        val logged = garminAuth.isAuthenticated()
        val latest = latestMeasurement
        val alreadySent = latest?.let { store.sentFingerprints().contains(it.fingerprint()) } == true
        garminLoginButton.visibility = if (logged) View.GONE else View.VISIBLE
        garminLogoutButton.visibility = if (logged) View.VISIBLE else View.GONE
        garminSendButton.visibility = if (logged) View.VISIBLE else View.GONE
        garminSendButton.isEnabled = logged && latest != null && !alreadySent && progress.visibility != View.VISIBLE
        garminStatus.text = when {
            !logged -> "Garmin Connect: niezalogowany."
            latest == null -> "Garmin Connect: zalogowano. Pobierz pomiar z MyTANITA."
            alreadySent -> "Garmin Connect: zalogowano. Ostatni pomiar jest już wysłany."
            else -> "Garmin Connect: zalogowano. Ostatni pomiar czeka na synchronizację."
        }
    }

    private fun setBusy(busy: Boolean, message: String) {
        syncButton.isEnabled = !busy
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        if (::garminSendButton.isInitialized) {
            if (busy) garminSendButton.isEnabled = false else refreshGarminUi()
        }
        if (message.isNotBlank()) status.text = message
    }

    private fun sectionTitle(text: String) = TextView(this).apply {
        this.text = text
        textSize = 19f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
        setPadding(0, 0, 0, dp(8))
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(Color.rgb(55, 55, 55))
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val REQ_GARMIN_LOGIN = 2001
    }
}
