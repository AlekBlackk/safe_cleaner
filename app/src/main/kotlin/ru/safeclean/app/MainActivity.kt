package ru.safeclean.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.safeclean.ui.screens.OverviewScreen
import ru.safeclean.ui.screens.OverviewViewModel
import ru.safeclean.ui.theme.SafeCleanTheme

class MainActivity : ComponentActivity() {
    private val overview: OverviewViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SafeCleanTheme {
                val volume by overview.state.collectAsStateWithLifecycle()
                OverviewScreen(volume, overview::refresh)
            }
        }
    }
}
