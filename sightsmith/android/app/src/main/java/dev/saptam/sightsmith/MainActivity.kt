package dev.saptam.sightsmith

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.text.InputType
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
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
 * The key is asked for once, on this screen, and named plainly with where free ones
 * come from. Local commands run with no key at all. A command that needs the model and
 * has no key says so in one line and stops; it never starts a task it cannot finish.
 */
class MainActivity : Activity() {

    private lateinit var settings: Settings
    private lateinit var serviceState: TextView
    private lateinit var result: TextView
    private lateinit var input: EditText
    private lateinit var runButton: Button
    private lateinit var keyField: EditText
    private lateinit var modelField: EditText
    private lateinit var baseField: EditText
    private lateinit var keyState: TextView
    private lateinit var providerPicker: Spinner

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        setContentView(build())
    }

    override fun onResume() {
        super.onResume()
        showServiceState()
        showKeyState()
    }

    private fun build(): ScrollView {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        column.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 28f
        })
        column.addView(TextView(this).apply {
            text = getString(R.string.tagline)
            textSize = 16f
            setPadding(0, pad / 2, 0, pad)
        })

        serviceState = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.DKGRAY)
        }
        column.addView(serviceState)

        column.addView(Button(this).apply {
            text = getString(R.string.enable_service)
            setOnClickListener { startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })

        // ---- the key card
        column.addView(TextView(this).apply {
            text = getString(R.string.key_title)
            textSize = 20f
            setPadding(0, pad, 0, pad / 4)
        })
        column.addView(TextView(this).apply {
            text = getString(R.string.free_keys)
            textSize = 14f
            setTextColor(Color.DKGRAY)
        })

        providerPicker = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                Providers.NAMES.map { Providers.label(it) }
            )
            setSelection(Providers.NAMES.indexOf(settings.provider).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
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
        column.addView(providerPicker)

        keyField = EditText(this).apply {
            hint = getString(R.string.key_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(settings.key)
        }
        column.addView(keyField)

        modelField = EditText(this).apply {
            hint = Providers.defaultModel(settings.provider)
            inputType = InputType.TYPE_CLASS_TEXT
            setText(settings.model)
        }
        column.addView(modelField)

        baseField = EditText(this).apply {
            hint = getString(R.string.base_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(settings.baseUrl)
        }
        column.addView(baseField)

        column.addView(Button(this).apply {
            text = getString(R.string.save_key)
            setOnClickListener { saveKey() }
        })

        keyState = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.DKGRAY)
            setPadding(0, pad / 2, 0, pad)
        }
        column.addView(keyState)

        // ---- the command
        input = EditText(this).apply {
            hint = getString(R.string.command_hint)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(false)
        }
        column.addView(input)

        runButton = Button(this).apply {
            text = getString(R.string.run)
            setOnClickListener { runCommand() }
        }
        column.addView(runButton)

        result = TextView(this).apply {
            textSize = 17f
            setPadding(0, pad, 0, 0)
        }
        column.addView(result)

        column.addView(TextView(this).apply {
            text = getString(R.string.local_help)
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setPadding(0, pad, 0, 0)
        })

        return ScrollView(this).apply { addView(column) }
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
        if (key.isNotEmpty()) keyField.setText(key)
        showKeyState()
        result.text = if (key.isEmpty()) {
            getString(R.string.key_missing)
        } else {
            getString(R.string.key_saved, Providers.label(settings.provider))
        }
    }

    private fun runCommand() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        val service = SightsmithService.instance()
        if (service == null) {
            result.text = getString(R.string.needs_service)
            return
        }

        val action = LocalGrammar.parse(text)
        if (action != null) {
            val problem = Rules.check(action)
            if (problem != null) {
                result.text = "I could not do that: $problem"
                return
            }
            runLocal(service, action)
            return
        }

        if (!settings.hasKey()) {
            result.text = getString(R.string.needs_model)
            return
        }
        runTask(service, text)
    }

    private fun runLocal(service: SightsmithService, action: Action) {
        runButton.isEnabled = false
        result.text = "Working: ${action.describe()}"
        Thread {
            val outcome = Runner(service).run(action)
            runOnUiThread {
                result.text = outcome.sentence(action)
                runButton.isEnabled = true
            }
        }.start()
    }

    private fun runTask(service: SightsmithService, task: String) {
        runButton.isEnabled = false
        result.text = "Working on it: $task"
        val provider = Providers.make(settings.provider, settings.key, settings.model, settings.baseUrl)
        Thread {
            val loop = Loop(
                service = service,
                provider = provider,
                settings = settings,
                confirm = { question -> ask(question) },
                say = { line -> runOnUiThread { result.text = line } }
            )
            val outcome = try {
                loop.run(task)
            } catch (exc: Exception) {
                Loop.Result(false, "That stopped: ${exc.message ?: exc.javaClass.simpleName}", emptyList())
            }
            runOnUiThread {
                result.text = buildString {
                    append(if (outcome.ok) "Done: " else "Not done: ")
                    append(outcome.message)
                    if (outcome.steps.isNotEmpty()) {
                        append("\n\n")
                        append(outcome.steps.joinToString("\n"))
                    }
                }
                runButton.isEnabled = true
            }
        }.start()
    }

    /** A spoken yes comes in stage 4; until then the screen asks and fails closed. */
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
}
