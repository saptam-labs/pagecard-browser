package dev.saptam.sightsmith

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The one screen.
 *
 * Edge to edge, since that is what Android 15 and 16 expect: the content is laid out
 * under the system bars and the insets are applied to the column, rather than the bars
 * being painted over or the window being shrunk. Predictive back is left to the system:
 * the manifest opts in and nothing here intercepts it, so the gesture animates the app
 * away properly.
 *
 * The look is a blurred backdrop with translucent rounded surfaces floating over it,
 * built on plain views: no Compose, no image library, and no cost when the app is not
 * in front.
 */
class MainActivity : Activity() {

    private lateinit var settings: Settings
    private lateinit var backdrop: ImageView
    private lateinit var serviceState: TextView
    private lateinit var result: TextView
    private lateinit var input: EditText
    private lateinit var runButton: Button
    private lateinit var keyField: EditText
    private lateinit var modelField: EditText
    private lateinit var baseField: EditText
    private lateinit var keyState: TextView
    private lateinit var providerPicker: Spinner
    private var pulse: ObjectAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        goEdgeToEdge()
        setContentView(build())
    }

    override fun onResume() {
        super.onResume()
        showServiceState()
        showKeyState()
        Backdrop.blur(backdrop, true)
    }

    override fun onPause() {
        // The blur is the only expensive thing on this screen: it goes when the app does.
        Backdrop.blur(backdrop, false)
        super.onPause()
    }

    override fun onDestroy() {
        pulse?.cancel()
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
            val pad = (16 * resources.displayMetrics.density).toInt()
            view.setPadding(left + pad, top + pad, right + pad, bottom + pad)
            insets
        }
    }

    private fun accent(): Int = try {
        if (Build.VERSION.SDK_INT >= 31) getColor(android.R.color.system_accent1_200)
        else Color.parseColor("#8AB4F8")
    } catch (exc: Exception) {
        Color.parseColor("#8AB4F8")
    }

    /** Motion is short and spring-like, and it stops entirely when the system asks. */
    private fun motionOn(): Boolean = try {
        ValueAnimator.areAnimatorsEnabled()
    } catch (exc: Exception) {
        true
    }

    private fun card(): LinearLayout {
        val density = resources.displayMetrics.density
        val pad = (18 * density).toInt()
        val view = LinearLayout(this)
        view.orientation = LinearLayout.VERTICAL
        view.setPadding(pad, pad, pad, pad)
        view.background = GradientDrawable().apply {
            cornerRadius = 28 * density
            setColor(Color.parseColor("#26FFFFFF"))
            setStroke((1 * density).toInt().coerceAtLeast(1), Color.parseColor("#4DFFFFFF"))
        }
        view.elevation = 8 * density
        view.clipToOutline = true
        view.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = (14 * density).toInt() }
        return view
    }

    private fun build(): FrameLayout {
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.parseColor("#0B0E13"))

        backdrop = ImageView(this)
        root.addView(
            backdrop,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        column.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 34f
            setTextColor(Color.WHITE)
        })
        column.addView(TextView(this).apply {
            text = getString(R.string.tagline)
            textSize = 16f
            setTextColor(Color.parseColor("#CCFFFFFF"))
            setPadding(0, pad / 2, 0, pad)
        })

        // ---- screen access
        val access = card()
        serviceState = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
        }
        access.addView(serviceState)
        access.addView(Button(this).apply {
            text = getString(R.string.enable_service)
            setOnClickListener { startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        column.addView(access)

        // ---- the key
        val key = card()
        key.addView(TextView(this).apply {
            text = getString(R.string.key_title)
            textSize = 20f
            setTextColor(Color.WHITE)
        })
        key.addView(TextView(this).apply {
            text = getString(R.string.free_keys)
            textSize = 14f
            setTextColor(Color.parseColor("#CCFFFFFF"))
            setPadding(0, pad / 4, 0, pad / 4)
        })
        key.addView(TextView(this).apply {
            text = getString(R.string.what_leaves)
            textSize = 13f
            setTextColor(Color.parseColor("#99FFFFFF"))
            setPadding(0, 0, 0, pad / 2)
        })

        providerPicker = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                Providers.NAMES.map { Providers.label(it) }
            )
            setSelection(Providers.NAMES.indexOf(settings.provider).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    settings.provider = Providers.NAMES[position]
                    keyField.setText(settings.key)
                    modelField.setText(settings.model)
                    modelField.hint = Providers.defaultModel(settings.provider)
                    baseField.setText(settings.baseUrl)
                    baseField.hint = Providers.defaultBase(settings.provider)
                    showKeyState()
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        key.addView(providerPicker)

        keyField = EditText(this).apply {
            hint = getString(R.string.key_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(settings.key)
        }
        key.addView(keyField)

        modelField = EditText(this).apply {
            hint = Providers.defaultModel(settings.provider)
            inputType = InputType.TYPE_CLASS_TEXT
            setText(settings.model)
        }
        key.addView(modelField)

        baseField = EditText(this).apply {
            hint = getString(R.string.base_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(settings.baseUrl)
        }
        key.addView(baseField)

        key.addView(Button(this).apply {
            text = getString(R.string.save_key)
            setOnClickListener { saveKey() }
        })
        keyState = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#CCFFFFFF"))
        }
        key.addView(keyState)
        column.addView(key)

        // ---- the command
        val command = card()
        input = EditText(this).apply {
            hint = getString(R.string.command_hint)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(false)
        }
        command.addView(input)

        runButton = Button(this).apply {
            text = getString(R.string.run)
            setOnClickListener { runCommand() }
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
        command.addView(runButton)

        result = TextView(this).apply {
            textSize = 17f
            setTextColor(Color.WHITE)
            setPadding(0, pad / 2, 0, 0)
        }
        command.addView(result)
        command.addView(TextView(this).apply {
            text = getString(R.string.local_help)
            textSize = 13f
            setTextColor(Color.parseColor("#99FFFFFF"))
            setPadding(0, pad / 2, 0, 0)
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

    private fun showKeyState() {
        keyState.text = if (settings.hasKey()) {
            getString(R.string.key_saved, Providers.label(settings.provider))
        } else {
            getString(R.string.key_missing)
        }
    }

    private fun saveKey() {
        val key = keyField.text.toString().trim()
        settings.key = key
        settings.model = modelField.text.toString().trim()
        settings.baseUrl = baseField.text.toString().trim()
        showKeyState()
        show(
            if (key.isEmpty()) getString(R.string.key_missing)
            else getString(R.string.key_saved, Providers.label(settings.provider))
        )
    }

    private fun runCommand() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        val service = SightsmithService.instance()
        if (service == null) {
            show(getString(R.string.needs_service))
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

        if (!settings.hasKey()) {
            show(getString(R.string.needs_model))
            return
        }
        runTask(service, text)
    }

    private fun runLocal(service: SightsmithService, action: Action) {
        runButton.isEnabled = false
        show("Working: ${action.describe()}")
        startPulse()
        Thread {
            val outcome = Runner(service).run(action)
            runOnUiThread {
                stopPulse()
                show(outcome.sentence(action))
                runButton.isEnabled = true
            }
        }.start()
    }

    private fun runTask(service: SightsmithService, task: String) {
        runButton.isEnabled = false
        show("Working on it: $task")
        startPulse()
        val provider = Providers.make(
            settings.provider, settings.key, settings.model, settings.baseUrl
        )
        Thread {
            val loop = Loop(
                service = service,
                provider = provider,
                settings = settings,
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
                show(
                    buildString {
                        append(if (outcome.ok) "Done: " else "Not done: ")
                        append(outcome.message)
                        if (outcome.steps.isNotEmpty()) {
                            append("\n\n")
                            append(outcome.steps.joinToString("\n"))
                        }
                    }
                )
                runButton.isEnabled = true
            }
        }.start()
    }

    /** A spoken yes comes with the voice stage; until then the screen asks, and fails closed. */
    private fun ask(question: String): Boolean {
        val latch = CountDownLatch(1)
        val yes = AtomicBoolean(false)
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

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && backdrop.drawable == null) {
            // Draw the gradient once the window has a size, so it fills the screen.
            val w = window.decorView.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            val h = window.decorView.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
            Backdrop.paint(backdrop, w, h, accent())
        }
    }
}
