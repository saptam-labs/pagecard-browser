package dev.saptam.sightsmith

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The one screen.
 *
 * For now it takes a typed command and runs it locally. A command that needs the
 * model says so in one line and stops; it does not start a task it cannot finish.
 */
class MainActivity : Activity() {

    private lateinit var serviceState: TextView
    private lateinit var result: TextView
    private lateinit var input: EditText
    private lateinit var runButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(build())
    }

    override fun onResume() {
        super.onResume()
        showServiceState()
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
            setOnClickListener { openAccessibilitySettings() }
        })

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

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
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
        if (action == null) {
            result.text = getString(R.string.needs_model)
            return
        }
        val problem = Rules.check(action)
        if (problem != null) {
            result.text = "I could not do that: $problem"
            return
        }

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
}
