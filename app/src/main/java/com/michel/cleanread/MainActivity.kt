package com.michel.cleanread

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.webkit.WebView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import org.jsoup.Jsoup

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var webView: WebView
    private var vpnActive = false

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            startService(Intent(this, LocalDnsVpnService::class.java))
            vpnActive = true
            statusText.text = "Bouclier Anti-Pub : ACTIF"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }

        statusText = TextView(this).apply {
            text = "Bouclier Anti-Pub : INACTIF"
            textSize = 18f
        }

        val toggleBtn = Button(this).apply {
            text = "Activer / Désactiver le bloqueur VPN"
            setOnClickListener { toggleVpn() }
        }

        webView = WebView(this).apply {
            settings.javaScriptEnabled = false
        }

        layout.addView(statusText)
        layout.addView(toggleBtn)
        layout.addView(webView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        ))

        setContentView(layout)
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun toggleVpn() {
        if (!vpnActive) {
            val vpnIntent = VpnService.prepare(this)
            if (vpnIntent != null) {
                vpnPermissionLauncher.launch(vpnIntent)
            } else {
                startService(Intent(this, LocalDnsVpnService::class.java))
                vpnActive = true
                statusText.text = "Bouclier Anti-Pub : ACTIF"
            }
        } else {
            val stopIntent = Intent(this, LocalDnsVpnService::class.java).apply { action = "STOP" }
            startService(stopIntent)
            vpnActive = false
            statusText.text = "Bouclier Anti-Pub : INACTIF"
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
                    statusText.text = "Article nettoyé (0 pub)"
                    webView.loadDataWithBaseURL(url, cleanHtml, "text/html", "UTF-8", null)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "Erreur de chargement : ${e.message}"
                }
            }
        }.start()
    }
}
