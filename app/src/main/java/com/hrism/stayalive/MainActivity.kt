package com.hrism.stayalive

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.hrism.stayalive.ui.StayAliveRoot
import com.hrism.stayalive.ui.StayAliveViewModel
import com.hrism.stayalive.ui.theme.StayAliveTheme

class MainActivity : ComponentActivity() {

    private val viewModel: StayAliveViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            StayAliveTheme {
                StayAliveRoot(viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onUiVisible()
    }

    override fun onPause() {
        viewModel.onUiHidden()
        super.onPause()
    }
}
