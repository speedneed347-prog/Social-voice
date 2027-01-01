package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.MainViewModel
import com.example.ui.PrivateLinkNavHost
import com.example.ui.theme.PrivateLinkTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModel.Factory((application as PrivateLinkApp).container.repository)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
            PrivateLinkTheme(themeMode = themeMode) {
                PrivateLinkNavHost(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as PrivateLinkApp).container.repository.startLanService()
    }
}
