package com.michel.cleanread

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.VpnService
import android.os.Bundle
import android.view.Gravity
import android.webkit.WebView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import org.jsoup.Jsoup

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var counterText: TextView
    private lateinit var toggleBtn: Button
    private lateinit var webView: WebView

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            startService(Intent(this, LocalDnsVpnService::class.java))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }

        statusText = TextView(this).apply {
            textSize = 20f
            gravity = Gravity.CENTER
            setPadding(16, 24, 16, 8)
        }

        counterText = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(16, 0, 16, 24)
        }

        toggleBtn = Button(this).apply {
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(24, 24, 24, 24)
            setOnClickListener { toggleVpn() }
        }

        webView = WebView(this).apply {
            settings.javaScriptEnabled = false
        }

        layout.addView(statusText)
        layout.addView(counterText)
        layout.addView(toggleBtn)
        layout.addView(webView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        ).apply { topMargin = 24 })

        setContentView(layout)

        LocalDnsVpnService.onStatusChanged = { active, count ->
            runOnUiThread { updateUi(active, count) }
        }

        updateUi(LocalDnsVpnService.isVpnRunning, LocalDnsVpnService.blockedCount)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        updateUi(LocalDnsVpnService.isVpnRunning, LocalDnsVpnService.blockedCount)
    }

    override fun onDestroy() {
        LocalDnsVpnService.onStatusChanged = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun updateUi(isActive: Boolean, blockedCount: Int) {
        if (isActive) {
            statusText.text = "● BOUCLIER OUVERT (ACTIF)"
            statusText.setTextColor(Color.parseColor("#2E7D32"))
            toggleBtn.text = "ARRÊTER LA PROTECTION"
            toggleBtn.setBackgroundColor(Color.parseColor("#960018"))
        } else {
            statusText.text = "● BOUCLIER FERMÉ (INACTIF)"
            statusText.setTextColor(Color.parseColor("#960018"))
            toggleBtn.text = "ACTIVER LA PROTECTION"
            toggleBtn.setBackgroundColor(Color.parseColor("#2E7D32"))
        }
        counterText.text = "Publicités bloquées cette session : $blockedCount"
    }

    private fun toggleVpn() {
        if (!LocalDnsVpnService.isVpnRunning) {
            val vpnIntent = VpnService.prepare(this)
            if (vpnIntent != null) {
                vpnPermissionLauncher.launch(vpnIntent)
            } else {
                startService(Intent(this, LocalDnsVpnService::class.java))
            }
        } else {
            val stopIntent = Intent(this, LocalDnsVpnService::class.java).apply { action = "STOP" }
            startService(stopIntent)
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val url = intent?.dataString ?: return
        statusText.text = "Nettoyage de l'article en cours..."

        Thread {
            try {
                val doc = Jsoup.connect(url)
                    .userAgent("Mozilla/5.0 (Linux; Android 15; SM-S931B)")
                    .timeout(8000)
                    .get()

                doc.select("script, iframe, ins, aside, .ad, .ads, .advertisement, [id*=cookie], [class*=cookie], [class*=banner]").remove()

                val title = doc.title()
                val paragraphs = doc.select("article p, main p, p").joinToString("") { "<p>${it.text()}</p>" }

                val cleanHtml = """
                    <html><head><meta name="viewport" content="width=device-width, initial-scale=1">
                    <style>
                        body { font-family: sans-serif; line-height: 1.6; padding: 16px; background: #121212; color: #EAEAEA; }
                        h1 { font-size: 22px; color: #FFFFFF; }
                        p { font-size: 17px; margin-bottom: 14px; }
                    </style></head>
                    <body><h1>$title</h1>$paragraphs</body></html>
                """.trimIndent()

                runOnUiThread {
                    updateUi(LocalDnsVpnService.isVpnRunning, LocalDnsVpnService.blockedCount)
                    webView.loadDataWithBaseURL(url, cleanHtml, "text/html", "UTF-8", null)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    updateUi(LocalDnsVpnService.isVpnRunning, LocalDnsVpnService.blockedCount)
                }
            }
        }.start()
    }
}
