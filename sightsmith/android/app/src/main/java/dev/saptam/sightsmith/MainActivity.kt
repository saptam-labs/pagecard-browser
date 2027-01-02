package dev.saptam.sightsmith

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The one screen.
 *
 * Edge to edge, under the system bars, with the insets applied to the content. The look
 * is a blurred backdrop with translucent surfaces over it, a display face for the title
 * and a clean face for everything else, all on plain views: no Compose, no image
 * library, no downloaded fonts.
 *
 * The provider list is the person's own: known names to start with, a custom endpoint
 * when they want one, and a hard ceiling of twenty-five with a plain line when it is
 * reached. No brand is privileged.
 */
class MainActivity : Activity() {

    private lateinit var settings: Settings
    private lateinit var backdrop: ImageView
    private lateinit var serviceState: TextView
    private lateinit var result: TextView
    private lateinit var input: EditText
    private lateinit var micButton: Button
    private lateinit var speaker: Speaker
    private var listener: Listener? = null
    private var answerAloud = false
    private lateinit var modeLine: TextView
    private val modePills = LinkedHashMap<Mode, Button>()
    private lateinit var runButton: Button
    private lateinit var providerRows: LinearLayout
    private lateinit var providerCount: TextView
    private lateinit var selectedLabel: TextView
    private lateinit var keyField: EditText
    private lateinit var modelField: EditText
    private lateinit var addLabel: EditText
    private lateinit var addBase: EditText
    private lateinit var addModel: EditText
    private lateinit var addKey: EditText
    private lateinit var modelState: TextView
    private lateinit var modelButton: Button
    private lateinit var store: ModelStore
    private var tier: OfflineTier? = null
    private lateinit var display: Typeface
    private lateinit var body: Typeface
    private var pulse: ObjectAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        store = ModelStore(this)
        // Bundled, not downloaded: one display face for the title, one for reading.
        // If the files are ever missing from the build, the system faces take over and
        // the screen still opens instead of crashing on the first frame.
        display = face("display.ttf", Typeface.SERIF)
        body = face("reading.ttf", Typeface.SANS_SERIF)
        speaker = Speaker(this).also { it.start() }
        listener = Listener(this)
        goEdgeToEdge()
        setContentView(build())
        refreshProviders()
        refreshModel()
        refreshMode()
    }

    private fun face(name: String, fallback: Typeface): Typeface = try {
        Typeface.createFromAsset(assets, name)
    } catch (exc: Exception) {
        fallback
    }

    override fun onResume() {
        super.onResume()
        showServiceState()
        Backdrop.blur(backdrop, true)
    }

    override fun onPause() {
        Backdrop.blur(backdrop, false)
        super.onPause()
    }

    override fun onDestroy() {
        pulse?.cancel()
        speaker.close()
        listener?.close()
        super.onDestroy()
    }

    private fun goEdgeToEdge() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        if (Build.VERSION.SDK_INT >= 31) {
            window.attributes = window.attributes.apply {
                @Suppress("DEPRECATION")
                flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            }
        }
    }

    private fun applyInsets(root: View) {
        root.setOnApplyWindowInsetsListener { view, insets ->
            val left: Int
            val top: Int
            val right: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                left = bars.left
                top = bars.top
                right = bars.right
                bottom = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                left = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                right = insets.systemWindowInsetRight
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            val pad = dp(16)
            view.setPadding(left + pad, top + pad, right + pad, bottom + pad)
            insets
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun accent(): Int = try {
        if (Build.VERSION.SDK_INT >= 31) getColor(android.R.color.system_accent1_200)
        else Color.parseColor("#8AB4F8")
    } catch (exc: Exception) {
        Color.parseColor("#8AB4F8")
    }

    private fun motionOn(): Boolean = try {
        ValueAnimator.areAnimatorsEnabled()
    } catch (exc: Exception) {
        true
    }

    private fun text(value: String, size: Float, color: Int, big: Boolean = false): TextView {
        val view = TextView(this)
        view.text = value
        view.textSize = size
        view.setTextColor(color)
        val face: Typeface = if (big) display else body
        view.typeface = face
        return view
    }

    private fun card(): LinearLayout {
        val view = LinearLayout(this)
        view.orientation = LinearLayout.VERTICAL
        val pad = dp(18)
        view.setPadding(pad, pad, pad, pad)
        view.background = GradientDrawable().apply {
            cornerRadius = dp(28).toFloat()
            setColor(Color.parseColor("#26FFFFFF"))
            setStroke(dp(1).coerceAtLeast(1), Color.parseColor("#4DFFFFFF"))
        }
        view.elevation = dp(8).toFloat()
        view.clipToOutline = true
        view.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) }
        return view
    }

    /** A quiet action for list rows: text, no chrome, so the rows stay calm. */
    private fun link(label: String, onTap: () -> Unit): TextView = TextView(this).apply {
        text = label
        typeface = body
        textSize = 15f
        setTextColor(accent())
        setPadding(dp(10), dp(6), dp(6), dp(6))
        setOnClickListener { onTap() }
    }

    private fun pill(label: String, onTap: () -> Unit): Button = Button(this).apply {
        text = label
        typeface = body
        textSize = 15f
        setOnClickListener { onTap() }
        setOnTouchListener { view, event ->
            if (motionOn()) {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> view.animate()
                        .scaleX(0.95f).scaleY(0.95f).setDuration(80).start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.animate()
                        .scaleX(1f).scaleY(1f).setDuration(180)
                        .setInterpolator(OvershootInterpolator(1.6f)).start()
                }
            }
            false
        }
    }

    private fun build(): FrameLayout {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.parseColor("#080A0F"))

        backdrop = ImageView(this)
        root.addView(
            backdrop,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        column.addView(text(getString(R.string.app_name), 40f, Color.WHITE, big = true))
        column.addView(text(getString(R.string.tagline), 16f, Color.parseColor("#CCFFFFFF")).apply {
            setPadding(0, dp(6), 0, dp(16))
        })

        // ---- screen access
        val access = card()
        serviceState = text("", 15f, Color.WHITE)
        access.addView(serviceState)
        access.addView(pill(getString(R.string.enable_service)) {
            startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        column.addView(access)

        // ---- providers
        val providers = card()
        providers.addView(text(getString(R.string.providers_title), 26f, Color.WHITE, big = true))
        providers.addView(text(getString(R.string.providers_blurb), 14f, Color.parseColor("#CCFFFFFF")).apply {
            setPadding(0, dp(4), 0, dp(8))
        })
        providerCount = text("", 13f, Color.parseColor("#99FFFFFF"))
        providers.addView(providerCount)

        providerRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        providers.addView(providerRows)

        selectedLabel = text("", 15f, Color.WHITE).apply { setPadding(0, dp(12), 0, dp(4)) }
        providers.addView(selectedLabel)

        keyField = EditText(this).apply {
            hint = getString(R.string.key_hint)
            typeface = body
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        providers.addView(keyField)

        modelField = EditText(this).apply {
            hint = getString(R.string.model_hint)
            typeface = body
            inputType = InputType.TYPE_CLASS_TEXT
        }
        providers.addView(modelField)

        providers.addView(pill(getString(R.string.save_key)) { saveKey() })

        providers.addView(text(getString(R.string.add_provider), 18f, Color.WHITE, big = true).apply {
            setPadding(0, dp(16), 0, dp(4))
        })
        addLabel = EditText(this).apply {
            hint = getString(R.string.add_label_hint)
            typeface = body
            inputType = InputType.TYPE_CLASS_TEXT
        }
        addBase = EditText(this).apply {
            hint = getString(R.string.add_base_hint)
            typeface = body
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        addModel = EditText(this).apply {
            hint = getString(R.string.model_hint)
            typeface = body
            inputType = InputType.TYPE_CLASS_TEXT
        }
        addKey = EditText(this).apply {
            hint = getString(R.string.key_hint)
            typeface = body
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        providers.addView(addLabel)
        providers.addView(addBase)
        providers.addView(addModel)
        providers.addView(addKey)
        providers.addView(pill(getString(R.string.add_button)) { addProvider() })
        column.addView(providers)

        // ---- what this phone is, and what it could run offline
        val device = card()
        device.addView(text(getString(R.string.device_title), 26f, Color.WHITE, big = true))
        val capability = DeviceCapability.read(this)
        val tier = OfflineTiers.forDevice(capability.totalRamMb)
        this.tier = tier
        device.addView(text(capability.summary(), 13f, Color.parseColor("#CCFFFFFF")).apply {
            setPadding(0, dp(4), 0, dp(8))
        })
        device.addView(
            text(
                getString(R.string.device_tier, tier.model.name, tier.model.sizeMb),
                16f, Color.WHITE
            )
        )
        device.addView(text(getString(R.string.device_can, tier.can), 13f, Color.parseColor("#CCFFFFFF")))
        device.addView(text(getString(R.string.device_cannot, tier.cannot), 13f, Color.parseColor("#CCFFFFFF")))
        device.addView(
            text(
                OfflineTiers.storageLine(capability.freeStorageMb, tier.model),
                12f, Color.parseColor("#99FFFFFF")
            ).apply { setPadding(0, dp(4), 0, 0) }
        )
        device.addView(
            text(
                getString(R.string.device_licence, tier.model.licence),
                12f, Color.parseColor("#99FFFFFF")
            )
        )
        device.addView(text(getString(R.string.device_app_size), 12f, Color.parseColor("#99FFFFFF")))
        modelState = text("", 13f, Color.parseColor("#CCFFFFFF")).apply { setPadding(0, dp(10), 0, dp(4)) }
        device.addView(modelState)
        modelButton = pill("") { onModelButton() }
        device.addView(modelButton)

        // ---- which model answers
        device.addView(text(getString(R.string.mode_title), 13f, Color.parseColor("#99FFFFFF")).apply {
            setPadding(0, dp(14), 0, dp(4))
        })
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (mode in Mode.values()) {
            val button = pill(modeLabel(mode)) {
                settings.setMode(mode)
                refreshMode()
                show(getString(R.string.mode_set, modeLabel(mode)))
            }
            modePills[mode] = button
            modeRow.addView(button)
        }
        device.addView(modeRow)
        modeLine = text("", 12f, Color.parseColor("#99FFFFFF")).apply { setPadding(0, dp(6), 0, 0) }
        device.addView(modeLine)
        column.addView(device)

        // ---- the command
        val command = card()
        input = EditText(this).apply {
            hint = getString(R.string.command_hint)
            typeface = body
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(false)
        }
        command.addView(input)
        micButton = pill(getString(R.string.speak)) { onMic() }
        command.addView(micButton)
        runButton = pill(getString(R.string.run)) { runCommand() }
        command.addView(runButton)
        result = text("", 17f, Color.WHITE).apply { setPadding(0, dp(8), 0, 0) }
        command.addView(result)
        command.addView(text(getString(R.string.local_help), 13f, Color.parseColor("#99FFFFFF")).apply {
            setPadding(0, dp(8), 0, 0)
        })
        column.addView(command)

        val scroll = ScrollView(this).apply { addView(column) }
        applyInsets(scroll)
        root.addView(
            scroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        return root
    }

    /**
     * The model flow: scan, recommend, read the licence, say yes, download, measure, and
     * step down if the phone is slower than its specifications suggested.
     */
    private fun modeLabel(mode: Mode): String = when (mode) {
        Mode.ONLINE -> getString(R.string.mode_online)
        Mode.OFFLINE -> getString(R.string.mode_offline)
        Mode.AUTOMATIC -> getString(R.string.mode_automatic)
    }

    /** The setting is shown as one line of plain English, not three dots and a guess. */
    private fun refreshMode() {
        val current = settings.mode()
        for ((mode, button) in modePills) {
            button.alpha = if (mode == current) 1f else 0.5f
        }
        modeLine.text = when (current) {
            Mode.ONLINE -> getString(R.string.mode_online_line)
            Mode.OFFLINE -> getString(R.string.mode_offline_line)
            Mode.AUTOMATIC -> getString(R.string.mode_automatic_line)
        }
    }

    private fun refreshModel() {
        val chosen = tier ?: return
        val model = chosen.model
        val ready = store.isReady(model)
        when {
            ready -> {
                val measured = store.measuredTokensPerSecond
                modelState.text = if (measured > 0) {
                    getString(R.string.model_ready, model.name) + " " +
                        Benchmark.Result(measured, "measured").sentence()
                } else {
                    getString(R.string.model_ready, model.name)
                }
                modelButton.text = getString(R.string.model_measure)
                modelButton.isEnabled = true
            }
            !store.licenceAccepted(model.repo) -> {
                modelState.text = getString(
                    R.string.device_tier, model.name, model.sizeMb
                )
                modelButton.text = getString(R.string.model_read_licence)
                modelButton.isEnabled = true
            }
            else -> {
                modelState.text = getString(
                    R.string.device_tier, model.name, model.sizeMb
                )
                modelButton.text = getString(R.string.model_download, model.name, model.sizeMb)
                modelButton.isEnabled = true
            }
        }
    }

    private fun onModelButton() {
        val chosen = tier ?: return
        val model = chosen.model
        if (store.isReady(model)) {
            measure(model)
            return
        }
        if (!store.licenceAccepted(model.repo)) {
            askLicence(model)
            return
        }
        download(model)
    }

    private fun askLicence(model: OfflineModel) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.model_licence_title, model.licence))
            .setMessage(
                getString(
                    R.string.model_licence_body,
                    model.name, model.licence, model.repo, model.sizeMb
                )
            )
            .setPositiveButton(getString(R.string.model_licence_yes)) { _, _ ->
                store.acceptLicence(model.repo)
                refreshModel()
            }
            .setNegativeButton(getString(R.string.no)) { _, _ -> }
            .show()
    }

    private fun download(model: OfflineModel) {
        if (!store.prepare()) {
            show(getString(R.string.model_download_failed))
            return
        }
        val freeMb = DeviceCapability.read(this).freeStorageMb
        if (!OfflineTiers.fits(freeMb, model)) {
            show(OfflineTiers.storageLine(freeMb, model))
            return
        }
        modelButton.isEnabled = false
        modelState.text = getString(R.string.model_downloading, 0, model.sizeMb)
        Thread {
            val ok = ModelDownloader.download(
                url = store.downloadUrl(model),
                target = store.fileFor(model),
                part = store.partFile(model),
                expectedMb = model.sizeMb,
                onProgress = { done, total ->
                    runOnUiThread {
                        modelState.text = getString(R.string.model_downloading, done, total)
                    }
                }
            )
            runOnUiThread {
                if (ok) {
                    store.chosenRepo = model.repo
                    modelButton.isEnabled = true
                    measure(model)
                } else {
                    modelState.text = getString(R.string.model_download_failed)
                    modelButton.isEnabled = true
                }
            }
        }.start()
    }

    private fun measure(model: OfflineModel) {
        if (!LlamaCppEngine.available) {
            modelState.text = getString(R.string.model_no_engine)
            return
        }
        modelButton.isEnabled = false
        modelState.text = getString(R.string.model_measuring)
        Thread {
            val engine = LlamaCppEngine()
            val result = try {
                if (engine.load(store.fileFor(model).absolutePath)) {
                    Benchmark.run(engine)
                } else {
                    null
                }
            } finally {
                engine.close()
            }
            runOnUiThread {
                modelButton.isEnabled = true
                if (result == null) {
                    modelState.text = getString(R.string.model_no_engine)
                    return@runOnUiThread
                }
                store.measuredTokensPerSecond = result.tokensPerSecond
                val smaller = OfflineTiers.nextBelow(tier ?: return@runOnUiThread)
                if (result.verdict == "too_slow" && smaller != null) {
                    // Step down: keep the file until the smaller one is downloaded, but
                    // stop recommending a model this phone cannot keep up with.
                    store.fileFor(model).delete()
                    store.measuredTokensPerSecond = 0.0
                    tier = smaller
                    modelState.text = getString(
                        R.string.model_step_down, smaller.model.name, smaller.model.sizeMb
                    )
                    refreshModel()
                } else {
                    modelState.text = getString(R.string.model_ready, model.name) + " " +
                        result.sentence()
                }
            }
        }.start()
    }

    private fun refreshProviders() {
        val entries = settings.entries()
        providerCount.text = getString(R.string.providers_count, entries.size, Settings.MAX_PROVIDERS)
        providerRows.removeAllViews()
        for (entry in entries) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            val names = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            names.addView(text(entry.label, 17f, Color.WHITE))
            names.addView(text(entry.baseUrl, 12f, Color.parseColor("#99FFFFFF")).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            row.addView(names)
            row.addView(link(if (settings.activeId() == entry.id) getString(R.string.in_use) else getString(R.string.use)) {
                settings.setActive(entry.id)
                refreshProviders()
                show(getString(R.string.using_provider, entry.label))
            })
            row.addView(link(getString(R.string.remove)) {
                settings.remove(entry.id)
                refreshProviders()
                show(getString(R.string.provider_removed, entry.label))
            })
            providerRows.addView(row)
        }

        val active = settings.active()
        if (active == null) {
            selectedLabel.text = getString(R.string.no_provider_selected)
            keyField.setText("")
            modelField.setText("")
            return
        }
        selectedLabel.text = getString(R.string.selected_provider, active.label)
        keyField.setText(settings.key(active.id))
        modelField.setText(active.model)
    }

    private fun saveKey() {
        val active = settings.active() ?: return
        settings.setKey(active.id, keyField.text.toString())
        settings.setModel(active.id, modelField.text.toString())
        refreshProviders()
        show(
            if (settings.hasKey(active.id)) getString(R.string.key_saved, active.label)
            else getString(R.string.key_missing)
        )
    }

    private fun addProvider() {
        val label = addLabel.text.toString().trim()
        val base = addBase.text.toString().trim()
        if (label.isEmpty() || base.isEmpty()) {
            show(getString(R.string.add_needs_name_and_url))
            return
        }
        val added = settings.add(label, base, addModel.text.toString(), addKey.text.toString())
        if (!added) {
            show(getString(R.string.provider_limit, Settings.MAX_PROVIDERS))
            return
        }
        addLabel.setText("")
        addBase.setText("")
        addModel.setText("")
        addKey.setText("")
        refreshProviders()
        show(getString(R.string.provider_added, label))
    }

    private fun show(text: String) {
        result.text = text
        if (!motionOn()) {
            result.alpha = 1f
            return
        }
        result.alpha = 0f
        result.scaleX = 0.97f
        result.scaleY = 0.97f
        result.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240)
            .setInterpolator(OvershootInterpolator(1.1f)).start()
    }

    private fun showAndSpeak(text: String) {
        show(text)
        if (answerAloud) speaker.say(text)
    }

    private fun startPulse() {
        if (!motionOn()) return
        pulse?.cancel()
        pulse = ObjectAnimator.ofFloat(result, "alpha", 1f, 0.5f).apply {
            duration = 620
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = DecelerateInterpolator()
            start()
        }
    }

    private fun stopPulse() {
        pulse?.cancel()
        pulse = null
        result.alpha = 1f
    }

    private fun showServiceState() {
        serviceState.text = if (SightsmithService.isRunning()) {
            getString(R.string.service_on)
        } else {
            getString(R.string.service_off)
        }
    }

    /**
     * One press, one sentence. The phone's own recogniser does the listening, the words
     * land in the same field the person would type into, and the same code runs them.
     */
    private fun onMic() {
        val ears = listener ?: return
        if (!ears.available()) {
            show(getString(R.string.no_recogniser))
            return
        }
        if (!ears.allowed()) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), MIC_CODE)
            return
        }
        listen()
    }

    private fun listen() {
        val ears = listener ?: return
        answerAloud = true
        show(getString(R.string.listening))
        ears.listen(
            onHeard = { said ->
                runOnUiThread {
                    input.setText(said)
                    input.setSelection(said.length)
                    runCommand()
                }
            },
            onProblem = { line ->
                runOnUiThread {
                    answerAloud = false
                    show(line)
                }
            },
            onEnd = { }
        )
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != MIC_CODE) return
        val granted = grantResults.isNotEmpty() &&
            grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) {
            listen()
        } else {
            answerAloud = false
            show(getString(R.string.no_microphone))
        }
    }

    private fun runCommand() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        val service = SightsmithService.instance()
        if (service == null) {
            show(getString(R.string.needs_service))
            return
        }

        // A named journey first: these need no model, no key and no network.
        val journey = Journeys.expand(text)
        if (journey != null) {
            runJourney(service, journey)
            return
        }

        val action = LocalGrammar.parse(text)
        if (action != null) {
            val problem = Rules.check(action)
            if (problem != null) {
                show("I could not do that: $problem")
                return
            }
            runLocal(service, action)
            return
        }

        val mode = settings.mode()
        val entry = settings.active()?.takeIf { settings.hasKey(it.id) }
        val model = tier?.model?.takeIf { store.isReady(it) }
        val measured = store.measuredTokensPerSecond
        val choice = Router.choose(
            mode = mode,
            onlineLabel = entry?.label,
            offlineLabel = model?.name,
            reachable = true,
            offlineUsable = measured >= Benchmark.USABLE
        )
        if (choice == null) {
            show(Router.nothingToSayIt(mode))
            return
        }
        if (choice.offline) {
            runOnPhone(service, text, choice)
            return
        }
        val online = entry
        if (online == null) {
            show(Router.nothingToSayIt(mode))
            return
        }
        runTask(service, text, online, choice)
    }

    /** Journeys are short and local: alarm, timer, and whatever else earns its place. */
    private fun runJourney(service: SightsmithService, steps: List<Action>) {
        runButton.isEnabled = false
        show("Working: ${steps.joinToString(", ") { it.describe() }}")
        startPulse()
        Thread {
            val done = steps.map { step -> step to Runner(service).run(step) }
            runOnUiThread {
                stopPulse()
                showAndSpeak(done.joinToString("\n") { (step, outcome) -> outcome.sentence(step) })
                runButton.isEnabled = true
            }
        }.start()
    }

    /** The same loop, with the phone's own model behind it. */
    private fun runOnPhone(service: SightsmithService, task: String, choice: Choice) {
        runButton.isEnabled = false
        show("Working on it, on this phone: $task")
        startPulse()
        Thread {
            val engine = LlamaCppEngine()
            val model = tier?.model
            val loaded = model != null && engine.load(store.fileFor(model).absolutePath)
            val outcome = if (!loaded) {
                Loop.Result(
                    false,
                    "The model on this phone would not load, and I have not claimed anything",
                    emptyList()
                )
            } else {
                try {
                    Loop(
                        service = service,
                        provider = LocalProvider(engine, choice.label),
                        settings = settings,
                        privacySaid = { true },
                        markPrivacySaid = { },
                        confirm = { question -> ask(question) },
                        say = { line -> runOnUiThread { show(line) } }
                    ).run(task)
                } catch (exc: Exception) {
                    Loop.Result(
                        false,
                        "That stopped before it finished, and I have not claimed anything",
                        emptyList()
                    )
                } finally {
                    engine.close()
                }
            }
            runOnUiThread {
                stopPulse()
                showAndSpeak(
                    buildString {
                        append(if (outcome.ok) "Done: " else "Not done: ")
                        append(outcome.message)
                        if (outcome.steps.isNotEmpty()) {
                            append("\n\n")
                            append(outcome.steps.joinToString("\n"))
                        }
                        append("\n\n")
                        append(choice.marker())
                    }
                )
                runButton.isEnabled = true
            }
        }.start()
    }

    private fun runLocal(service: SightsmithService, action: Action) {
        runButton.isEnabled = false
        show("Working: ${action.describe()}")
        startPulse()
        Thread {
            val outcome = Runner(service).run(action)
            runOnUiThread {
                stopPulse()
                showAndSpeak(outcome.sentence(action))
                runButton.isEnabled = true
            }
        }.start()
    }

    private fun runTask(
        service: SightsmithService,
        task: String,
        entry: ProviderEntry,
        choice: Choice
    ) {
        runButton.isEnabled = false
        show("Working on it: $task")
        startPulse()
        val provider = Providers.make(entry, settings.key(entry.id))
        Thread {
            val loop = Loop(
                service = service,
                provider = provider,
                settings = settings,
                privacySaid = { settings.privacySaid(entry.id) },
                markPrivacySaid = { settings.markPrivacySaid(entry.id) },
                confirm = { question -> ask(question) },
                say = { line -> runOnUiThread { show(line) } }
            )
            val outcome = try {
                loop.run(task)
            } catch (exc: Exception) {
                Loop.Result(
                    false,
                    "That stopped before it finished, and I have not claimed anything",
                    emptyList()
                )
            }
            runOnUiThread {
                stopPulse()
                showAndSpeak(
                    buildString {
                        append(if (outcome.ok) "Done: " else "Not done: ")
                        append(outcome.message)
                        if (outcome.steps.isNotEmpty()) {
                            append("\n\n")
                            append(outcome.steps.joinToString("\n"))
                        }
                        append("\n\n")
                        append(choice.marker())
                    }
                )
                runButton.isEnabled = true
            }
        }.start()
    }

    /**
     * A question that must be answered before anything happens. It is read out, shown on
     * screen, and either a tap or a spoken yes moves it along. No answer means no.
     */
    private fun ask(question: String): Boolean {
        val latch = CountDownLatch(1)
        val yes = AtomicBoolean(false)
        speaker.say(question)
        listenForAnswer { said -> yes.set(said); latch.countDown() }
        runOnUiThread {
            AlertDialog.Builder(this)
                .setMessage(question)
                .setPositiveButton(getString(R.string.yes)) { _, _ ->
                    yes.set(true)
                    latch.countDown()
                }
                .setNegativeButton(getString(R.string.no)) { _, _ -> latch.countDown() }
                .setOnCancelListener { latch.countDown() }
                .show()
        }
        latch.await(60, TimeUnit.SECONDS)
        return yes.get()
    }

    /** Listens for a yes or a no while the question is on screen. Silence is a no. */
    private fun listenForAnswer(onAnswer: (Boolean) -> Unit) {
        val ears = listener ?: return
        if (!ears.available() || !ears.allowed()) return
        ears.listen(
            onHeard = { said -> onAnswer(YesNo.yes(said)) },
            onProblem = { },
            onEnd = { }
        )
    }

    private companion object {
        const val MIC_CODE = 7311
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && backdrop.drawable == null) {
            val w = window.decorView.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            val h = window.decorView.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
            Backdrop.paint(backdrop, w, h, accent())
        }
    }
}
