package com.example.evaluacion2

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import java.io.IOException

@Composable
internal fun CuentasScreen(vm: AppViewModel) {
    val cuentasLocales by remember(vm) { vm.cuentas() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val token = remember(vm) { vm.tokenReservas() }
    val scope = rememberCoroutineScope()
    var cuentaEditada by remember { mutableStateOf<User?>(null) }
    var rutRol by remember { mutableStateOf<String?>(null) }
    var mensaje by remember { mutableStateOf<String?>(null) }
    var cuentasServidor by remember(token) { mutableStateOf<List<CuentaRemota>?>(null) }
    var cargandoServidor by remember { mutableStateOf(false) }
    var errorServidor by remember { mutableStateOf<String?>(null) }

    suspend fun cargarCuentas() {
        if (token == null) {
            errorServidor = "Inicia sesión como Inspector para consultar las cuentas."
            cuentasServidor = null
            return
        }
        cargandoServidor = true
        errorServidor = null
        try {
            cuentasServidor = RedApi.cuentas(token)
        } catch (error: ApiException) {
            cuentasServidor = null
            errorServidor = error.message ?: "No se pudieron cargar las cuentas."
        } catch (_: IOException) {
            cuentasServidor = null
            errorServidor = "No se pudo conectar con el servicio de cuentas."
        } finally {
            cargandoServidor = false
        }
    }

    LaunchedEffect(token) { cargarCuentas() }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Cuentas creadas", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(enabled = !cargandoServidor, onClick = { scope.launch { cargarCuentas() } }) {
                    Text("Actualizar")
                }
            }
            Button(onClick = { rutRol = "" }) { Text("Asignar rol por RUT") }
            mensaje?.let { Text(it) }
            errorServidor?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (cargandoServidor) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (cuentasServidor == null) {
                Text("Se muestran las cuentas guardadas en este dispositivo mientras no se pueda consultar el servidor.")
            }
        }
        val listaRemota = cuentasServidor
        if (listaRemota != null) {
            if (listaRemota.isEmpty()) item { Text("Todavía no hay cuentas registradas en el servidor.") }
            items(listaRemota, key = { it.rut }) { cuenta ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(cuenta.nombre, style = MaterialTheme.typography.titleMedium)
                        Text(cuenta.correo)
                        Text("RUT: ${cuenta.rut}")
                        Text("Rol: ${cuenta.rol.etiquetaCuenta()}")
                        TextButton(onClick = { rutRol = cuenta.rut }) { Text("Cambiar rol") }
                    }
                }
            }
        } else {
            if (cuentasLocales.isEmpty()) item { Text("No hay cuentas guardadas en este dispositivo.") }
            items(cuentasLocales, key = { it.id }) { cuenta ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(cuenta.name, style = MaterialTheme.typography.titleMedium)
                        Text(cuenta.email)
                        Text("RUT: ${cuenta.rut}")
                        Row {
                            TextButton(onClick = { cuentaEditada = cuenta }) { Text("Editar cuenta") }
                            TextButton(onClick = { rutRol = cuenta.rut }) { Text("Cambiar rol") }
                        }
                    }
                }
            }
        }
    }

    cuentaEditada?.let { cuenta ->
        var nombre by remember(cuenta.id) { mutableStateOf(cuenta.name) }
        var correo by remember(cuenta.id) { mutableStateOf(cuenta.email) }
        EdicionCuentaDialog(
            titulo = "Editar cuenta",
            onDismiss = { cuentaEditada = null },
            guardar = { vm.editarCuenta(cuenta.id, nombre, correo) },
            onSuccess = { mensaje = "Cuenta actualizada"; cuentaEditada = null },
            scope = scope
        ) {
            OutlinedTextField(nombre, { nombre = it }, label = { Text("Nombre") }, singleLine = true)
            OutlinedTextField(correo, { correo = it }, label = { Text("Correo") }, singleLine = true)
        }
    }

    rutRol?.let { inicial ->
        var entrada by remember(inicial) { mutableStateOf(inicial) }
        var rol by remember(inicial) { mutableStateOf<RolRed?>(null) }
        EdicionCuentaDialog(
            titulo = "Cambiar rol",
            onDismiss = { rutRol = null },
            guardar = {
                val token = vm.tokenReservas()
                val destino = entrada.trim()
                val nuevoRol = rol
                when {
                    token == null -> "Inicia sesión para asignar roles."
                    Validators.rut(destino) != null -> Validators.rut(destino)
                    nuevoRol == null -> "Selecciona un rol."
                    else -> try {
                        RedApi.asignarRolPorRut(destino, nuevoRol, token)
                        null
                    } catch (error: ApiException) {
                        error.message ?: "No se pudo cambiar el rol."
                    } catch (_: IOException) {
                        "No se pudo conectar con el servicio de salas."
                    }
                }
            },
            onSuccess = {
                mensaje = "Rol actualizado"
                rutRol = null
                scope.launch { cargarCuentas() }
            },
            scope = scope
        ) {
            if (inicial.isEmpty()) {
                OutlinedTextField(entrada, { entrada = it }, label = { Text("RUT de la cuenta") }, singleLine = true)
            }
            listOf(RolRed.DOCENTE to "Docente", RolRed.INSPECTOR to "Inspector", RolRed.SIN_ROL to "Sin rol").forEach { (opcion, etiqueta) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = rol == opcion, onClick = { rol = opcion })
                    Text(etiqueta)
                }
            }
        }
    }
}

private fun RolRed.etiquetaCuenta(): String = when (this) {
    RolRed.DOCENTE -> "Docente"
    RolRed.INSPECTOR -> "Inspector"
    RolRed.SIN_ROL -> "Sin rol"
}

@Composable
private fun EdicionCuentaDialog(
    titulo: String,
    onDismiss: () -> Unit,
    guardar: suspend () -> String?,
    onSuccess: () -> Unit,
    scope: kotlinx.coroutines.CoroutineScope,
    contenido: @Composable () -> Unit
) {
    var error by remember { mutableStateOf<String?>(null) }
    var guardando by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!guardando) onDismiss() },
        title = { Text(titulo) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                contenido()
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = !guardando, onClick = {
                guardando = true
                scope.launch {
                    try {
                        error = guardar()
                        if (error == null) onSuccess()
                    } finally {
                        guardando = false
                    }
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(enabled = !guardando, onClick = onDismiss) { Text("Cancelar") } }
    )
}
