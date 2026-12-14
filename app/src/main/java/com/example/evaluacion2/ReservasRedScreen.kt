package com.example.evaluacion2

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal const val permisoRedLocal = "android.permission.ACCESS_LOCAL_NETWORK"
private val formatoHora = DateTimeFormatter.ofPattern("HH:mm")

@Composable
internal fun CamposHoraReserva(
    inicio: String,
    fin: String,
    cambiarInicio: (String) -> Unit,
    cambiarFin: (String) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CampoHoraReserva("Inicio", inicio, cambiarInicio, Modifier.weight(1f))
        CampoHoraReserva("Término", fin, cambiarFin, Modifier.weight(1f))
    }
}

@Composable
private fun CampoHoraReserva(etiqueta: String, hora: String, cambiar: (String) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val horaActual = runCatching { LocalTime.parse(hora) }.getOrDefault(LocalTime.of(8, 30))
    Box(modifier) {
        OutlinedTextField(
            value = hora.formatoHora12(),
            onValueChange = {},
            label = { Text(etiqueta) },
            placeholder = { Text("h:mm AM/PM") },
            readOnly = true,
            singleLine = true,
            trailingIcon = { Icon(Icons.Default.AccessTime, contentDescription = null) },
            modifier = Modifier.fillMaxWidth()
        )
        Box(Modifier.matchParentSize().clickable {
            TimePickerDialog(
                context,
                { _, hourOfDay, minute -> cambiar("%02d:%02d".format(java.util.Locale.US, hourOfDay, minute)) },
                horaActual.hour,
                horaActual.minute,
                false
            ).show()
        })
    }
}

@Composable
internal fun BotonesDecisionReserva(
    modifier: Modifier = Modifier,
    habilitados: Boolean = true,
    decidir: (Boolean) -> Unit
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(modifier = Modifier.weight(1f), enabled = habilitados, onClick = { decidir(true) }) {
            Text("Aprobar")
        }
        Button(
            modifier = Modifier.weight(1f),
            enabled = habilitados,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            onClick = { decidir(false) }
        ) { Text("Rechazar") }
    }
}

// Elige sola entre la lista en red (con internet) y la guardada en el teléfono (sin conexión).
@Composable
internal fun ReservasScreen(
    vm: AppViewModel,
    abrirSolicitud: Int = 0,
    abrirReservaEvento: Int = 0,
    reservaNotificacionId: String? = null
) {
    val local by vm.modoLocal.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        AvisoDeConexion(vm, local)
        if (local) SolicitudesScreen(vm, abrirSolicitud)
        else ReservasRedScreen(
            vm,
            abrirSolicitud = abrirSolicitud,
            abrirReservaEvento = abrirReservaEvento,
            reservaNotificacionId = reservaNotificacionId
        )
    }
}

@Composable
internal fun CatalogoSalasScreen(vm: AppViewModel) {
    val local by vm.modoLocal.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        AvisoDeConexion(vm, local)
        if (local) SalasScreen(vm) else ReservasRedScreen(vm, soloSalas = true)
    }
}

// Informa en qué modo está la app y cuántas solicitudes esperan para subirse.
@Composable
private fun AvisoDeConexion(vm: AppViewModel, local: Boolean) {
    val pendientes by vm.pendientesDeEnvio.collectAsStateWithLifecycle()
    val texto = when {
        local && pendientes > 0 ->
            "Sin conexión · ${textoSolicitudesGuardadas(pendientes)} en este teléfono. Se enviarán al volver internet."
        local -> "Sin conexión · se muestran los datos guardados en este teléfono."
        pendientes > 0 -> "Enviando ${textoSolicitudesGuardadas(pendientes)}…"
        else -> null
    } ?: return
    Text(
        texto,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
    )
}

// Gestiona el formulario por fecha y mantiene sincronizadas las listas en red.
@Composable
internal fun ReservasRedScreen(
    vm: AppViewModel,
    soloSalas: Boolean = false,
    abrirSolicitud: Int = 0,
    abrirReservaEvento: Int = 0,
    reservaNotificacionId: String? = null
) {
    val rut by vm.userRut.collectAsStateWithLifecycle()
    val nombreDocente by vm.userName.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Android 17 exige autorización para acceder a los servicios locales del emulador.
    val requierePermiso = Build.VERSION.SDK_INT >= 37 && RedApi.usaRedLocal
    var accesoLocal by remember {
        mutableStateOf(!requierePermiso ||
            ContextCompat.checkSelfPermission(context, permisoRedLocal) == PackageManager.PERMISSION_GRANTED)
    }
    val pedirAcceso = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        accesoLocal = it
    }
    // Consulta el rol del servidor antes de habilitar operaciones de escritura.
    val rol by vm.rolRed.collectAsStateWithLifecycle()
    val docente = rol == RolRed.DOCENTE
    val inspector = rol == RolRed.INSPECTOR
    val token = remember(rut) { vm.tokenReservas() }
    var salas by remember { mutableStateOf(emptyList<SalaRemota>()) }
    var reservas by remember { mutableStateOf(emptyList<ReservaRemota>()) }
    var cargando by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var filtroSalas by rememberSaveable { mutableStateOf<EstadoSalaLocal?>(null) }
    val instante by observarHoraReservas()
    val fechaActual = instante.toLocalDate().toString()
    val horaActual = instante.toLocalTime().format(formatoHora)
    var mostrarSala by remember { mutableStateOf(false) }
    var mostrarFormularioReserva by remember { mutableStateOf(false) }
    var salaEditada by remember { mutableStateOf<SalaRemota?>(null) }
    var salaPorEliminar by remember { mutableStateOf<SalaRemota?>(null) }
    var reservaEditada by remember { mutableStateOf<ReservaRemota?>(null) }
    var reservaParaRevisar by remember { mutableStateOf<ReservaRemota?>(null) }
    var reservaPorCancelar by remember { mutableStateOf<ReservaRemota?>(null) }
    var reservaPorRechazar by remember { mutableStateOf<ReservaRemota?>(null) }
    var motivoRechazo by rememberSaveable { mutableStateOf("") }
    var ultimoEventoSolicitud by rememberSaveable { mutableStateOf(0) }
    var ultimoEventoReservaAbierta by rememberSaveable { mutableStateOf(0) }

    LaunchedEffect(abrirSolicitud, docente, token, soloSalas, salas.size) {
        if (abrirSolicitud > ultimoEventoSolicitud && docente && token != null && !soloSalas && salas.isNotEmpty()) {
            ultimoEventoSolicitud = abrirSolicitud
            reservaEditada = null
            mostrarFormularioReserva = true
        }
    }

    LaunchedEffect(abrirReservaEvento, reservaNotificacionId, reservas, inspector, soloSalas) {
        if (abrirReservaEvento > ultimoEventoReservaAbierta && inspector && !soloSalas &&
            !reservaNotificacionId.isNullOrBlank()) {
            val reserva = reservas.firstOrNull { it.id == reservaNotificacionId }
            if (reserva != null) {
                ultimoEventoReservaAbierta = abrirReservaEvento
                if (!reserva.aprobada && !reserva.rechazada) reservaParaRevisar = reserva
            }
        }
    }

    // Carga los dos catálogos y conserva la sala seleccionada si sigue disponible.
    suspend fun actualizar() {
        val rolActual = token?.let { vm.consultarRol(it) } ?: RolRed.SIN_ROL
        if (token == vm.tokenReservas()) vm.actualizarRol(rolActual)
        val nuevasSalas = RedApi.salas()
        val nuevasReservas = RedApi.reservas(token)
        salas = ordenarPorNumeroDeSala(nuevasSalas) { it.nombre }
        reservas = ordenarReservasPorFechaCercana(nuevasReservas, ReservaRemota::fecha, ReservaRemota::inicio)
            .sortedBy { if (rolActual == RolRed.INSPECTOR && !it.aprobada && !it.rechazada) 0 else 1 }
    }

    // Controla la espera y muestra los mensajes sin interrumpir la navegación.
    suspend fun ejecutar(accion: suspend () -> Unit) {
        cargando = true
        error = null
        try {
            accion()
        } catch (cancelado: CancellationException) {
            throw cancelado
        } catch (fallo: ApiException) {
            error = fallo.message
        } catch (_: Exception) {
            error = "No fue posible comunicarse con los servicios. Verifica que ambos estén activos."
        } finally {
            cargando = false
        }
    }

    LaunchedEffect(accesoLocal) {
        if (!accesoLocal) return@LaunchedEffect
        ejecutar { actualizar() }
        while (true) {
            delay(30_000)
            if (!cargando) ejecutar { actualizar() }
        }
    }

    fun estadoSala(id: String): String =
        if (reservas.any { it.aprobada && it.salaId == id && it.fecha == fechaActual &&
                horaActual >= it.inicio && horaActual < it.fin }) "Ocupada ahora"
        else "Disponible ahora"

    if (soloSalas) {
        fun estadoSalaRemota(id: String): EstadoSalaLocal {
            val bloques = reservas.asSequence()
                .filter { it.aprobada && it.salaId == id }
                .mapNotNull { reserva ->
                    runCatching {
                        val fecha = LocalDate.parse(reserva.fecha)
                        fecha.atTime(LocalTime.parse(reserva.inicio)) to
                            fecha.atTime(LocalTime.parse(reserva.fin))
                    }.getOrNull()
                }
                .toList()
            return when {
                bloques.any { (inicio, fin) -> instante >= inicio && instante < fin } -> EstadoSalaLocal.OCUPADA
                bloques.isNotEmpty() && bloques.all { (_, fin) -> instante >= fin } -> EstadoSalaLocal.TERMINADA
                else -> EstadoSalaLocal.DISPONIBLE
            }
        }

        val salasVisibles = remember(salas, reservas, instante, filtroSalas) {
            salas.map { sala -> sala to estadoSalaRemota(sala.id) }
                .filter { (_, estado) -> filtroSalas == null || filtroSalas == estado }
        }

        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(selected = filtroSalas == null, onClick = { filtroSalas = null }, label = { Text("Todas") })
                EstadoSalaLocal.entries.filter { it != EstadoSalaLocal.TERMINADA }.forEach { estado ->
                    FilterChip(
                        selected = filtroSalas == estado,
                        onClick = { filtroSalas = estado },
                        label = { Text(estado.filtro) }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(instante.etiquetaHoraEscuela(), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!accesoLocal) {
                    Button(onClick = { pedirAcceso.launch(permisoRedLocal) }) { Text("Permitir red local") }
                }
                if (inspector) {
                    Button(enabled = accesoLocal && token != null && !cargando, onClick = {
                        salaEditada = null
                        mostrarSala = true
                    }) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Añadir sala")
                    }
                }
            }
            if (cargando) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            if (salasVisibles.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        if (salas.isEmpty()) "No hay salas en red." else "No hay salas con este estado.",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp)
                ) {
                    items(salasVisibles, key = { (sala, _) -> sala.id }) { (sala, estado) ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.MeetingRoom,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(36.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        sala.nombre,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        if (error == null) estado.etiqueta else "Estado sin verificar",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (estado == EstadoSalaLocal.OCUPADA) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.primary
                                    )
                                    reservas.asSequence()
                                        .filter { it.aprobada && it.salaId == sala.id &&
                                            (it.fecha > fechaActual || (it.fecha == fechaActual && it.inicio > horaActual)) }
                                        .minWithOrNull(compareBy(ReservaRemota::fecha, ReservaRemota::inicio))
                                        ?.let {
                                            Text(
                                                "Próxima reserva · ${it.fecha} · ${it.inicio.formatoHora12()} a ${it.fin.formatoHora12()}",
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    Text(
                                        if (sala.capacidad > 0) "Capacidad: ${sala.capacidad} personas"
                                        else "Capacidad por confirmar",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    if (sala.ubicacion.isNotBlank()) Text(
                                        "Ubicación: ${sala.ubicacion}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (inspector) {
                                    IconButton(enabled = !cargando, onClick = {
                                        salaEditada = sala
                                        mostrarSala = true
                                    }) {
                                        Icon(Icons.Default.Edit, contentDescription = "Editar sala ${sala.nombre}")
                                    }
                                    IconButton(enabled = !cargando, onClick = { salaPorEliminar = sala }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Eliminar sala ${sala.nombre}",
                                            tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (mostrarSala && inspector && token != null) {
            NuevaSalaRedDialog(salaEditada, onDismiss = { mostrarSala = false }, onSubmit = { nombre, capacidad, ubicacion ->
                mostrarSala = false
                scope.launch {
                    ejecutar {
                        RedApi.guardarSala(salaEditada?.id, nombre, capacidad, ubicacion, token)
                        actualizar()
                    }
                }
            })
        }
        salaPorEliminar?.let { sala ->
            AlertDialog(
                onDismissRequest = { if (!cargando) salaPorEliminar = null },
                title = { Text("Eliminar sala") },
                text = { Text("¿Quieres eliminar ${sala.nombre} del catálogo?") },
                confirmButton = {
                    Button(enabled = !cargando, onClick = {
                        scope.launch {
                            ejecutar {
                                RedApi.eliminarSala(sala.id, token ?: return@ejecutar)
                                salaPorEliminar = null
                                if (salaEditada?.id == sala.id) salaEditada = null
                                actualizar()
                            }
                        }
                    }) { Text("Eliminar") }
                },
                dismissButton = {
                    TextButton(enabled = !cargando, onClick = { salaPorEliminar = null }) { Text("Cancelar") }
                }
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            if (!accesoLocal) {
                Text("Permite el acceso a la red local para conectar con los servicios de la escuela.")
                TextButton(onClick = { pedirAcceso.launch(permisoRedLocal) }) { Text("Permitir red local") }
            }
            if (token == null) Text("Inicia sesión para trabajar con tu rol.")
            else if (rol == RolRed.SIN_ROL && !cargando) Text("Tu cuenta necesita un rol asignado. Pide a un Inspector que lo asigne con tu RUT.")
            if (cargando) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        item {
            if (docente) {
                Spacer(Modifier.height(8.dp))
                Button(
                    enabled = accesoLocal && salas.isNotEmpty() && !cargando,
                    onClick = { reservaEditada = null; mostrarFormularioReserva = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Solicitar sala")
                }
            }
            if (docente && salas.isEmpty() && !cargando && error == null) {
                Text("No hay salas disponibles en la nube.")
            }
        }
        item { Text("Reservas registradas", style = MaterialTheme.typography.titleLarge) }
        if (inspector && accesoLocal && error == null) item {
            val pendientes = reservas.count { !it.aprobada && !it.rechazada }
            Text(if (pendientes == 0) "No hay solicitudes pendientes de aprobación en red."
                else "Solicitudes pendientes de aprobación: $pendientes")
        }
        if (accesoLocal && reservas.isEmpty() && !cargando && error == null) item { Text("Todavía no hay reservas.") }
        // Expone la cancelación solo cuando el servidor identifica la reserva como propia.
        items(reservas, key = { it.id }) { reserva ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text(reserva.sala, style = MaterialTheme.typography.titleMedium)
                    Text("${reserva.fecha} · ${reserva.inicio.formatoHora12()} a ${reserva.fin.formatoHora12()}")
                    val nombreVisible = reserva.docenteNombre.ifBlank { if (reserva.propia) nombreDocente else "" }
                    val rutVisible = reserva.docenteRut.ifBlank { if (reserva.propia) rut else "" }
                    if (nombreVisible.isNotBlank()) Text("Docente: $nombreVisible")
                    if (rutVisible.isNotBlank()) {
                        Text("RUT verificado: $rutVisible", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(etiquetaSolicitud(reserva.aprobada, reserva.rechazada))
                    if (reserva.rechazada && reserva.motivoRechazo.isNotBlank() && (inspector || reserva.propia)) {
                        Text("Motivo del rechazo: ${reserva.motivoRechazo}", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (inspector && !reserva.aprobada && !reserva.rechazada && token != null) {
                        BotonesDecisionReserva(habilitados = !cargando) { aprobar ->
                            if (aprobar) {
                                scope.launch {
                                    ejecutar {
                                        RedApi.resolverReserva(reserva.id, true, token)
                                        actualizar()
                                    }
                                }
                            } else {
                                motivoRechazo = ""
                                reservaPorRechazar = reserva
                            }
                        }
                    }
                    if (inspector && !reserva.rechazada) TextButton(enabled = !cargando, onClick = {
                        reservaEditada = reserva
                        mostrarFormularioReserva = true
                    }) { Text("Editar solicitud") }
                    if (!reserva.rechazada && token != null && (inspector || (docente && reserva.propia))) {
                        TextButton(enabled = !cargando, onClick = { reservaPorCancelar = reserva }) {
                            Text("Cancelar reserva")
                        }
                    }
                }
            }
        }
    }

    reservaParaRevisar?.let { reserva ->
        AlertDialog(
            onDismissRequest = { if (!cargando) reservaParaRevisar = null },
            title = { Text("Solicitud pendiente") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${reserva.sala} · ${reserva.fecha}")
                    Text("${reserva.inicio.formatoHora12()} a ${reserva.fin.formatoHora12()}")
                    reserva.docenteNombre.takeIf { it.isNotBlank() }?.let { Text("Docente: $it") }
                    reserva.docenteRut.takeIf { it.isNotBlank() }?.let { Text("RUT: $it") }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = !cargando, onClick = {
                        reservaParaRevisar = null
                        motivoRechazo = ""
                        reservaPorRechazar = reserva
                    }) { Text("Rechazar") }
                    Button(enabled = !cargando && token != null, onClick = {
                        val tokenActual = token ?: return@Button
                        scope.launch {
                            ejecutar {
                                RedApi.resolverReserva(reserva.id, true, tokenActual)
                                reservaParaRevisar = null
                                actualizar()
                            }
                        }
                    }) { Text("Aceptar") }
                }
            },
            dismissButton = {
                TextButton(enabled = !cargando, onClick = { reservaParaRevisar = null }) { Text("Cerrar") }
            }
        )
    }

    reservaPorRechazar?.let { reserva ->
        AlertDialog(
            onDismissRequest = { if (!cargando) reservaPorRechazar = null },
            title = { Text("Rechazar solicitud") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Escribe el motivo. El docente lo verá junto con la notificación.")
                    OutlinedTextField(
                        value = motivoRechazo,
                        onValueChange = { motivoRechazo = it },
                        label = { Text("Motivo del rechazo") },
                        enabled = !cargando,
                        minLines = 2,
                        maxLines = 4
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !cargando && motivoRechazo.isNotBlank() && token != null,
                    onClick = {
                        val tokenActual = token ?: return@Button
                        scope.launch {
                            ejecutar {
                                RedApi.resolverReserva(reserva.id, false, tokenActual, motivoRechazo.trim())
                                reservaPorRechazar = null
                                if (reservaEditada?.id == reserva.id) reservaEditada = null
                                motivoRechazo = ""
                                actualizar()
                            }
                        }
                    }
                ) { Text("Rechazar") }
            },
            dismissButton = {
                TextButton(enabled = !cargando, onClick = { reservaPorRechazar = null }) { Text("Volver") }
            }
        )
    }

    reservaPorCancelar?.let { reserva ->
        if (token != null && (inspector || (docente && reserva.propia))) {
            AlertDialog(
                onDismissRequest = { reservaPorCancelar = null },
                title = { Text("Cancelar reserva") },
                text = { Text("${reserva.sala} · ${reserva.fecha} · ${reserva.inicio.formatoHora12()} a ${reserva.fin.formatoHora12()}") },
                confirmButton = {
                    Button(onClick = {
                        reservaPorCancelar = null
                        scope.launch {
                            ejecutar {
                                RedApi.cancelar(reserva.id, token)
                                if (reservaEditada?.id == reserva.id) reservaEditada = null
                                actualizar()
                            }
                        }
                    }) { Text("Cancelar reserva") }
                },
                dismissButton = { TextButton(onClick = { reservaPorCancelar = null }) { Text("Volver") } }
            )
        }
    }

    if (mostrarFormularioReserva && token != null &&
        (docente || (inspector && reservaEditada != null))
    ) {
        SolicitarReservaRedDialog(
            salas = salas,
            reservas = reservas,
            reserva = reservaEditada,
            nombreDocente = nombreDocente,
            rut = rut,
            cargando = cargando,
            onDismiss = {
                mostrarFormularioReserva = false
                reservaEditada = null
            },
            onSubmit = { solicitud, informarError ->
                scope.launch {
                    cargando = true
                    error = null
                    try {
                        RedApi.reservar(
                            solicitud.salaId,
                            solicitud.fecha,
                            solicitud.inicio,
                            solicitud.fin,
                            token,
                            solicitud.docenteNombre,
                            solicitud.docenteRut,
                            reservaEditada?.id
                        )
                        actualizar()
                        mostrarFormularioReserva = false
                        reservaEditada = null
                    } catch (cancelado: CancellationException) {
                        throw cancelado
                    } catch (fallo: ApiException) {
                        error = fallo.message
                        informarError(fallo.message ?: "No se pudo guardar la solicitud.")
                    } catch (_: Exception) {
                        val mensaje = "No se pudo guardar la solicitud. Revisa la conexión."
                        error = mensaje
                        informarError(mensaje)
                    } finally {
                        cargando = false
                    }
                }
            }
        )
    }

    if (mostrarSala && inspector && token != null) {
        NuevaSalaRedDialog(salaEditada, onDismiss = { mostrarSala = false }, onSubmit = { nombre, capacidad, ubicacion ->
            mostrarSala = false
            scope.launch {
                ejecutar {
                    RedApi.guardarSala(salaEditada?.id, nombre, capacidad, ubicacion, token)
                    actualizar()
                }
            }
        })
    }
}

private data class ReservaRedSolicitud(
    val salaId: String,
    val fecha: String,
    val inicio: String,
    val fin: String,
    val docenteNombre: String,
    val docenteRut: String
)

@Composable
private fun SolicitarReservaRedDialog(
    salas: List<SalaRemota>,
    reservas: List<ReservaRemota>,
    reserva: ReservaRemota?,
    nombreDocente: String,
    rut: String,
    cargando: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (ReservaRedSolicitud, (String) -> Unit) -> Unit
) {
    val context = LocalContext.current
    val ahora by observarHoraReservas()
    var salaId by rememberSaveable(reserva?.id) {
        mutableStateOf(reserva?.salaId ?: salas.firstOrNull()?.id.orEmpty())
    }
    var fechaTexto by rememberSaveable(reserva?.id) {
        mutableStateOf(reserva?.fecha ?: ahora.toLocalDate().toString())
    }
    var inicio by rememberSaveable(reserva?.id) { mutableStateOf(reserva?.inicio ?: "08:30") }
    var fin by rememberSaveable(reserva?.id) { mutableStateOf(reserva?.fin ?: "10:00") }
    var menuSalas by remember { mutableStateOf(false) }
    var errorFormulario by remember { mutableStateOf<String?>(null) }
    val fecha = LocalDate.parse(fechaTexto)
    val errorHorario = errorHorarioReserva(inicio, fin)
    val salasDisponibles = if (errorHorario == null) {
        salas.filter { sala ->
            reservas.none {
                it.aprobada && it.id != reserva?.id && it.salaId == sala.id && it.fecha == fechaTexto &&
                    inicio < it.fin && fin > it.inicio
            }
        }
    } else emptyList()
    val salaSeleccionada = salasDisponibles.firstOrNull { it.id == salaId }
        ?: salasDisponibles.firstOrNull()
    val nombreSolicitante = reserva?.docenteNombre?.takeIf { it.isNotBlank() } ?: nombreDocente
    val rutSolicitante = reserva?.docenteRut?.takeIf { it.isNotBlank() } ?: rut

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (reserva == null) "Solicitar sala" else "Editar solicitud") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(ahora.etiquetaHoraEscuela(), style = MaterialTheme.typography.labelMedium)
                OutlinedButton(onClick = {
                    DatePickerDialog(context, { _, year, month, day ->
                        fechaTexto = LocalDate.of(year, month + 1, day).toString()
                        errorFormulario = null
                    }, fecha.year, fecha.monthValue - 1, fecha.dayOfMonth).show()
                }) { Text("Fecha · $fechaTexto") }

                Box(Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { menuSalas = true },
                        enabled = salasDisponibles.isNotEmpty() && !cargando,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(salaSeleccionada?.let {
                            "${it.nombre} · ${if (it.capacidad > 0) "${it.capacidad} personas" else "capacidad por confirmar"}"
                        } ?: "Sin salas disponibles")
                    }
                    DropdownMenu(expanded = menuSalas, onDismissRequest = { menuSalas = false }) {
                        salasDisponibles.forEach { sala ->
                            DropdownMenuItem(
                                text = { Text("${sala.nombre} · ${sala.capacidad} personas") },
                                onClick = {
                                    salaId = sala.id
                                    menuSalas = false
                                    errorFormulario = null
                                }
                            )
                        }
                    }
                }
                salaSeleccionada?.let { sala ->
                    Text(
                        if (sala.capacidad > 0) "Capacidad: ${sala.capacidad} personas" else "Capacidad por confirmar",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (sala.ubicacion.isNotBlank()) Text(sala.ubicacion, style = MaterialTheme.typography.bodySmall)
                }

                CamposHoraReserva(
                    inicio,
                    fin,
                    { inicio = it; errorFormulario = null },
                    { fin = it; errorFormulario = null }
                )
                errorHorario?.let { Text(it, color = MaterialTheme.colorScheme.error) }

                Text("Docente: $nombreSolicitante", style = MaterialTheme.typography.bodyMedium)
                if (rutSolicitante.isNotBlank()) {
                    Text("RUT verificado: $rutSolicitante", style = MaterialTheme.typography.bodySmall)
                } else if (reserva != null) {
                    Text("Esta solicitud antigua no tiene el RUT guardado.", style = MaterialTheme.typography.bodySmall)
                }
                errorFormulario?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                enabled = salaSeleccionada != null && errorHorario == null && !cargando,
                onClick = {
                    val selected = checkNotNull(salaSeleccionada)
                    onSubmit(
                        ReservaRedSolicitud(
                            selected.id,
                            fechaTexto,
                            inicio,
                            fin,
                            nombreSolicitante,
                            rutSolicitante
                        ),
                        { errorFormulario = it }
                    )
                }
            ) { Text(if (reserva == null) "Enviar solicitud" else "Guardar cambios") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

// Pide los datos de la sala antes de enviarlos al microservicio.
@Composable
private fun NuevaSalaRedDialog(sala: SalaRemota?, onDismiss: () -> Unit, onSubmit: (String, Int, String) -> Unit) {
    var nombre by rememberSaveable(sala?.id) { mutableStateOf(sala?.nombre.orEmpty()) }
    var capacidad by rememberSaveable(sala?.id) { mutableStateOf(sala?.capacidad?.toString().orEmpty()) }
    var ubicacion by rememberSaveable(sala?.id) { mutableStateOf(sala?.ubicacion.orEmpty()) }
    val cupos = capacidad.toIntOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (sala == null) "Agregar sala en red" else "Modificar sala") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(nombre, { nombre = it }, label = { Text("Nombre") }, singleLine = true)
                OutlinedTextField(capacidad, { capacidad = it }, label = { Text("Capacidad") }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                OutlinedTextField(ubicacion, { ubicacion = it }, label = { Text("Ubicación") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(enabled = nombre.isNotBlank() && cupos != null && cupos > 0, onClick = {
                onSubmit(nombre, checkNotNull(cupos), ubicacion)
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}




