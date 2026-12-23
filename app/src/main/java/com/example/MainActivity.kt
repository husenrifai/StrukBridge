package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.printer.IncomingPrintParser
import com.example.ui.MainScreen
import com.example.ui.PrintBridgeViewModel
import com.example.ui.theme.NoorPrintBridgeTheme

class MainActivity : ComponentActivity() {

    private val viewModel: PrintBridgeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (savedInstanceState == null) {
            dispatchIncomingIntent(intent)
        }

        setContent {
            NoorPrintBridgeTheme {
                MainScreen(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dispatchIncomingIntent(intent)
    }

    private fun dispatchIncomingIntent(incoming: Intent?) {
        if (IncomingPrintParser.isSupportedAction(incoming)) {
            viewModel.handleIncomingIntent(incoming)
            // Bersihkan intent setelah dikonsumsi agar rotasi layar tidak membuka dialog ulang
            setIntent(Intent(Intent.ACTION_MAIN))
        }
    }
}
