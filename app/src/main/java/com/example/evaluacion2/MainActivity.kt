package com.example.evaluacion2

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.evaluacion2.ui.theme.Evaluacion2Theme

// Punto de entrada de Android. Crea la interfaz Compose con el ViewModel compartido.
class MainActivity : ComponentActivity() {
    private var solicitudAbrirNotificaciones by mutableIntStateOf(0)
    private var solicitudAbrirReserva by mutableIntStateOf(0)
    private var reservaNotificacionId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        procesarDestinoNotificacion(intent)
        enableEdgeToEdge()
        setContent {
            Evaluacion2Theme {
                Surface(Modifier.fillMaxSize()) {
                    Box(
                        Modifier.fillMaxSize().safeDrawingPadding().imePadding()
                    ) {
                        val vm: AppViewModel = viewModel()
                        App(
                            vm,
                            solicitudAbrirNotificaciones = solicitudAbrirNotificaciones,
                            solicitudAbrirReserva = solicitudAbrirReserva,
                            reservaNotificacionId = reservaNotificacionId
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        procesarDestinoNotificacion(intent)
    }

    private fun procesarDestinoNotificacion(intent: android.content.Intent) {
        val reservaId = intent.getStringExtra("reserva_id")
        if (intent.getBooleanExtra("abrir_reserva", false) && !reservaId.isNullOrBlank()) {
            reservaNotificacionId = reservaId
            solicitudAbrirReserva++
        } else if (intent.getBooleanExtra("abrir_notificaciones", false)) {
            solicitudAbrirNotificaciones++
        }
    }
}
