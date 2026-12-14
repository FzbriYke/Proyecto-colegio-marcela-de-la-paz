package com.example.evaluacion2

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun NotificacionesScreen(vm: AppViewModel, onNoLeidasChanged: (Int) -> Unit = {}) {
    val rut by vm.userRut.collectAsStateWithLifecycle()
    val token = remember(rut) { vm.tokenReservas() }
    var lista by remember { mutableStateOf<List<NotificacionRemota>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var cargando by remember { mutableStateOf(true) }

    suspend fun actualizar() {
        if (token == null) {
            error = "Inicia sesión para consultar tus notificaciones."
            cargando = false
            return
        }
        try {
            lista = RedApi.notificaciones(token)
            onNoLeidasChanged(lista.count { !it.leida })
            error = null
        } catch (e: Exception) {
            error = e.message ?: "No se pudieron cargar las notificaciones."
        } finally {
            cargando = false
        }
    }

    LaunchedEffect(token) { actualizar() }

    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Notificaciones", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.recargarNotificaciones { nuevas, fallo ->
                if (nuevas != null) {
                    lista = nuevas
                    onNoLeidasChanged(nuevas.count { !it.leida })
                }
                error = fallo
                cargando = false
            } }) { Text("Actualizar") }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (cargando) {
            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        } else if (lista.isEmpty()) {
            Text("Todavía no tienes notificaciones.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(lista, key = { it.id }) { aviso ->
                    Card(Modifier.fillMaxWidth().clickable(enabled = !aviso.leida) {
                        vm.marcarNotificacionLeida(aviso.id) { fallo ->
                            if (fallo == null) {
                                lista = lista.map { if (it.id == aviso.id) it.copy(leida = true) else it }
                                onNoLeidasChanged(lista.count { !it.leida })
                            } else error = fallo
                        }
                    }) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(aviso.titulo, style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                if (!aviso.leida) Text("Nueva", color = MaterialTheme.colorScheme.primary)
                            }
                            Text(aviso.mensaje)
                            Text(aviso.fechaLegible(), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

private fun NotificacionRemota.fechaLegible(): String = runCatching {
    val fecha = Instant.parse(creadoEn).atZone(ZoneId.systemDefault())
    fecha.format(DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale("es", "CL")))
}.getOrDefault(creadoEn)
