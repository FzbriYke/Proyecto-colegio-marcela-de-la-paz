package com.example.evaluacion2

import android.graphics.Bitmap
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.TableRestaurant
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.ContextCompat
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import java.io.IOException

private data class Tab(
    val route: String,
    val label: String,
    val icon: ImageVector
)

// Define las pestañas de reservas en red, gestión local y perfil.
private val tabs = listOf(
    Tab("inicio", "Inicio", Icons.Default.Home),
    Tab("salas", "Salas", Icons.Default.TableRestaurant),
    Tab("reservas", "Reservas", Icons.Default.Edit),
    Tab("perfil", "Perfil", Icons.Default.Person)
)

@OptIn(ExperimentalMaterial3Api::class)
// Conecta la navegación inferior con las pantallas de la sesión.
@Composable
fun MainScreen(
    vm: AppViewModel,
    onLogout: () -> Unit,
    solicitudAbrirNotificaciones: Int = 0,
    solicitudAbrirReserva: Int = 0,
    reservaNotificacionId: String? = null
) {
    val nav = rememberNavController()
    val context = LocalContext.current
    val rol by vm.rolRed.collectAsStateWithLifecycle()
    val rut by vm.userRut.collectAsStateWithLifecycle()
    val token = remember(rut) { vm.tokenReservas() }
    var notificacionesSinLeer by remember { mutableStateOf(0) }
    var eventoSolicitarSala by rememberSaveable { mutableStateOf(0) }
    var eventoAbrirReserva by rememberSaveable { mutableStateOf(0) }
    var reservaAbrirId by rememberSaveable { mutableStateOf<String?>(null) }
    val pestañas = if (rol == RolRed.INSPECTOR) tabs + Tab("cuentas", "Cuentas", Icons.Default.Person) else tabs
    val route = nav.currentBackStackEntryAsState().value?.destination?.route

    fun abrirReserva(id: String) {
        reservaAbrirId = id
        eventoAbrirReserva++
        nav.navigate("reservas") {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(solicitudAbrirReserva, reservaNotificacionId) {
        if (solicitudAbrirReserva > 0 && !reservaNotificacionId.isNullOrBlank()) {
            abrirReserva(reservaNotificacionId)
        }
    }
    LaunchedEffect(solicitudAbrirNotificaciones) {
        if (solicitudAbrirNotificaciones > 0) nav.navigate("notificaciones") { launchSingleTop = true }
    }
    LaunchedEffect(token) {
        if (token == null) return@LaunchedEffect
        val prefs = context.getSharedPreferences("session", android.content.Context.MODE_PRIVATE)
        val claveIds = "notificaciones_vistas_$token"
        var conocidas = prefs.getStringSet(claveIds, emptySet()).orEmpty().toMutableSet()
        while (true) {
            try {
                val avisos = RedApi.notificaciones(token)
                notificacionesSinLeer = avisos.count { !it.leida }
                // Al volver a abrir la app, también muestra avisos sin leer que llegaron
                // mientras el Inspector no la tenía abierta. La consulta inicial no debe
                // descartarlos: el servidor conserva el estado de leída.
                avisos.filter { !it.leida && it.id !in conocidas }
                    .forEach { mostrarNotificacionLocal(context, it) }
                conocidas = avisos.take(250).map { it.id }.toMutableSet()
                prefs.edit().putStringSet(claveIds, HashSet(conocidas)).apply()
            } catch (_: Exception) {
                // Se reintenta en el próximo ciclo; la bandeja conserva los avisos en el servidor.
            }
            delay(30_000)
        }
    }
    val title = pestañas.firstOrNull { it.route == route }?.label ?: if (route == "notificaciones") "Notificaciones" else ""

    Scaffold(
        topBar = {
            if (route != "inicio") CenterAlignedTopAppBar(title = { Text(title) })
        },
        bottomBar = {
            BoxWithConstraints {
                val compacto = maxWidth < 400.dp
                NavigationBar {
                pestañas.forEach { tab ->
                    NavigationBarItem(
                        selected = route == tab.route,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, tab.label) },
                        label = {
                            Text(if (compacto) when (tab.route) {
                                "salas" -> "Salas"
                                else -> tab.label
                            } else tab.label, maxLines = 1)
                        }
                    )
                }
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = "inicio",
            modifier = Modifier.padding(padding),
            enterTransition = { fadeIn() },
            exitTransition = { fadeOut() }
        ) {
            composable("inicio") {
                InicioScreen(
                    vm = vm,
                    notificacionesSinLeer = notificacionesSinLeer,
                    solicitarSala = {
                        eventoSolicitarSala++
                        nav.navigate("reservas") {
                            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    navegar = { destino ->
                        nav.navigate(destino) {
                            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                )
            }
            composable("notificaciones") {
                NotificacionesScreen(
                    vm,
                    onNoLeidasChanged = { notificacionesSinLeer = it },
                    onAbrirReserva = ::abrirReserva
                )
            }
            composable("reservas") { ReservasScreen(vm, eventoSolicitarSala, eventoAbrirReserva, reservaAbrirId) }
            composable("salas") { CatalogoSalasScreen(vm) }
            composable("perfil") { ProfileScreen(vm, onLogout) }
            composable("cuentas") {
                if (rol == RolRed.INSPECTOR) CuentasScreen(vm)
            }
        }
    }
}

@Composable
private fun InicioScreen(
    vm: AppViewModel,
    notificacionesSinLeer: Int,
    solicitarSala: () -> Unit,
    navegar: (String) -> Unit
) {
    val context = LocalContext.current
    val solicitarPermiso = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val nombre by vm.userName.collectAsStateWithLifecycle()
    val rol by vm.rolRed.collectAsStateWithLifecycle()
    val salasLocales by vm.salas.collectAsStateWithLifecycle()
    val solicitudesLocales by vm.solicitudes.collectAsStateWithLifecycle()
    val rut by vm.userRut.collectAsStateWithLifecycle()
    val token = remember(rut) { vm.tokenReservas() }
    val ahora by observarHoraReservas()
    val hoy = ahora.toLocalDate().toString()
    val horaActual = ahora.toLocalTime().toString().take(5)
    var salasRed by remember { mutableStateOf(emptyList<SalaRemota>()) }
    var reservasRed by remember { mutableStateOf(emptyList<ReservaRemota>()) }
    var salaSeleccionada by remember { mutableStateOf<SalaInicioCard?>(null) }

    val modoLocal by vm.modoLocal.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !context.getSharedPreferences("session", android.content.Context.MODE_PRIVATE)
                .getBoolean("notificaciones_permiso_solicitado", false)
        ) {
            context.getSharedPreferences("session", android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("notificaciones_permiso_solicitado", true).apply()
            solicitarPermiso.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Sin conexión se usan las salas guardadas; al volver internet se consulta de nuevo el servidor.
    LaunchedEffect(rut, modoLocal) {
        if (modoLocal) {
            salasRed = emptyList()
            reservasRed = emptyList()
            return@LaunchedEffect
        }
        while (true) {
            vm.sincronizarSalasDesdeNube { }
            try {
                if (token != null) vm.actualizarRol(vm.consultarRol(token))
                salasRed = RedApi.salas()
                reservasRed = RedApi.reservas(token)
            } catch (_: Exception) {
                salasRed = emptyList()
                reservasRed = emptyList()
            }
            delay(30_000)
        }
    }

    val salasInicio = if (salasRed.isNotEmpty()) {
        ordenarPorNumeroDeSala(salasRed) { it.nombre }.map { sala ->
            val local = salasLocales.firstOrNull { it.nombre.equals(sala.nombre, ignoreCase = true) }
            SalaInicioItem(sala.id, sala.nombre, sala.capacidad, sala.ubicacion, sala.id, local?.id)
        }
    } else {
        ordenarPorNumeroDeSala(salasLocales) { it.nombre }
            .map { SalaInicioItem(it.id.toString(), it.nombre, it.capacidad, it.ubicacion, null, it.id) }
    }
    val reservasDeHoy = reservasRed.filter { it.fecha == hoy }.sortedBy { it.inicio }
    val tarjetasSalas = salasInicio.map { sala ->
        val reservaRedActual = if (sala.idRed != null) reservasRed.firstOrNull {
            it.aprobada && !it.rechazada && it.salaId == sala.idRed && it.fecha == hoy &&
                horaActual >= it.inicio && horaActual < it.fin
        } else {
            null
        }
        val reservaLocalActual = if (sala.idRed == null && sala.idLocal != null) {
            solicitudesLocales.firstOrNull {
                it.salaId == sala.idLocal && it.aprobada && !it.rechazada && it.fecha == hoy &&
                    horaActual >= it.horaInicio && horaActual < it.horaFin
            }
        } else {
            null
        }
        val local = sala.idLocal?.let { id -> salasLocales.firstOrNull { it.id == id } }
        SalaInicioCard(
            sala = sala,
            ocupada = reservaRedActual != null || reservaLocalActual != null ||
                (local != null && estadoSalaLocal(
                    solicitudesLocales.filter { it.salaId == local.id }, ahora, local.restablecidaEn
                ) == EstadoSalaLocal.OCUPADA),
            horario = reservaRedActual?.let { "${it.inicio.formatoHora12()} a ${it.fin.formatoHora12()}" }
                ?: reservaLocalActual?.let { "${it.horaInicio.formatoHora12()} a ${it.horaFin.formatoHora12()}" },
            docente = reservaRedActual?.docenteNombre?.takeIf { it.isNotBlank() }
                ?: reservaLocalActual?.docenteNombre?.takeIf { it.isNotBlank() }
        )
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(R.drawable.logo_marcela_paz),
                contentDescription = "Logo de la Escuela Escritora Marcela Paz",
                modifier = Modifier.size(68.dp),
                contentScale = ContentScale.Fit
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (nombre.isBlank()) "Hola" else "Hola, $nombre", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    when (rol) {
                        RolRed.DOCENTE -> "Docente"
                        RolRed.INSPECTOR -> "Inspector"
                        RolRed.SIN_ROL -> "Cuenta escolar"
                    },
                    style = MaterialTheme.typography.bodyLarge
                )
            }
            IconButton(onClick = { navegar("notificaciones") }) {
                BadgedBox(badge = {
                    if (notificacionesSinLeer > 0) {
                        Badge { Text(if (notificacionesSinLeer > 99) "99+" else notificacionesSinLeer.toString()) }
                    }
                }) {
                    Icon(Icons.Default.Notifications, contentDescription = "Ver notificaciones sin leer")
                }
            }
        }


        Button(
            onClick = solicitarSala,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Solicitar sala")
        }

        SeccionSalasInicio(
            titulo = "Salas disponibles",
            salas = tarjetasSalas.filterNot { it.ocupada },
            mensajeVacio = "No hay salas disponibles ahora.",
            onSalaClick = { salaSeleccionada = it }
        )

        SeccionSalasInicio(
            titulo = "Salas ocupadas",
            salas = tarjetasSalas.filter { it.ocupada },
            mensajeVacio = "No hay salas ocupadas ahora.",
            onSalaClick = { salaSeleccionada = it }
        )

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Reservas de hoy", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    navegar("reservas")
                }) { Text("Ver todas") }
            }
            Text(ahora.format(java.time.format.DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", java.util.Locale("es", "CL"))))
            if (reservasDeHoy.isEmpty()) {
                Text("No hay reservas para hoy.")
            } else {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    reservasDeHoy.forEach { reserva ->
                        Card(
                            modifier = Modifier.width(278.dp),
                            border = BorderStroke(
                                2.dp,
                                when {
                                    reserva.rechazada -> MaterialTheme.colorScheme.error
                                    !reserva.aprobada -> Color(0xFF1976D2)
                                    else -> Color(0xFF388E3C)
                                }
                            ),
                            colors = CardDefaults.cardColors(
                                containerColor = when {
                                    reserva.rechazada -> MaterialTheme.colorScheme.errorContainer
                                    !reserva.aprobada -> if (isSystemInDarkTheme()) Color(0xFF162A43) else Color(0xFFE3F2FD)
                                    isSystemInDarkTheme() -> Color(0xFF183A25)
                                    else -> Color(0xFFE2F3E7)
                                }
                            ),
                            elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(etiquetaSolicitud(reserva.aprobada, reserva.rechazada),
                                    style = MaterialTheme.typography.labelLarge)
                                Text(reserva.sala, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text("${reserva.inicio.formatoHora12()} a ${reserva.fin.formatoHora12()}")
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    salaSeleccionada?.let { seleccionada ->
        AlertDialog(
            onDismissRequest = { salaSeleccionada = null },
            title = { Text(seleccionada.sala.nombre) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (seleccionada.ocupada) "Ocupada ahora" else "Disponible ahora",
                        fontWeight = FontWeight.Bold,
                        color = if (seleccionada.ocupada) MaterialTheme.colorScheme.error
                        else if (isSystemInDarkTheme()) Color(0xFF81C784) else Color(0xFF2E7D32)
                    )
                    Text("Capacidad: ${if (seleccionada.sala.capacidad > 0) "${seleccionada.sala.capacidad} personas" else "por confirmar"}")
                    if (seleccionada.sala.ubicacion.isNotBlank()) {
                        Text("Ubicación: ${seleccionada.sala.ubicacion}")
                    }
                    if (seleccionada.ocupada) {
                        Text("Horario: ${seleccionada.horario ?: "No disponible"}")
                        Text("Docente: ${seleccionada.docente ?: "No informado"}")
                    } else {
                        Text("No hay una reserva en curso para esta sala.")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { salaSeleccionada = null }) { Text("Cerrar") }
            }
        )
    }
}

private data class SalaInicioItem(
    val key: String,
    val nombre: String,
    val capacidad: Int,
    val ubicacion: String,
    val idRed: String?,
    val idLocal: Int?
)

private data class SalaInicioCard(
    val sala: SalaInicioItem,
    val ocupada: Boolean,
    val horario: String? = null,
    val docente: String? = null
)

@Composable
private fun SeccionSalasInicio(
    titulo: String,
    salas: List<SalaInicioCard>,
    mensajeVacio: String,
    onSalaClick: (SalaInicioCard) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(titulo, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (salas.isEmpty()) {
            Text(mensajeVacio)
        } else {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                salas.forEach { item ->
                    val oscuro = isSystemInDarkTheme()
                    val borde = if (item.ocupada) MaterialTheme.colorScheme.error
                    else if (oscuro) Color(0xFF66BB6A) else Color(0xFF388E3C)
                    val fondo = if (item.ocupada) MaterialTheme.colorScheme.errorContainer
                    else if (oscuro) Color(0xFF183A25) else Color(0xFFE2F3E7)
                    val colorEstado = if (item.ocupada) MaterialTheme.colorScheme.onErrorContainer
                    else if (oscuro) Color(0xFFB9F6CA) else Color(0xFF1B5E20)
                    Card(
                        modifier = Modifier.width(278.dp).clickable { onSalaClick(item) },
                        border = BorderStroke(2.dp, borde),
                        colors = CardDefaults.cardColors(containerColor = fondo),
                        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
                    ) {
                        Column(
                            Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                if (item.ocupada) "Ocupada ahora" else "Disponible",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = colorEstado
                            )
                            Text(item.sala.nombre, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("Capacidad: ${if (item.sala.capacidad > 0) "${item.sala.capacidad} personas" else "por confirmar"}")
                        }
                    }
                }
            }
        }
    }
}

// Lee la foto interna con un tamaño acotado para mostrarla en el perfil.
private fun loadBitmap(path: String): ImageBitmap? {
    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
    val bmp = BitmapFactory.decodeFile(path, opts) ?: return null

    val degrees = when (
        ExifInterface(path).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
        )
    ) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    val result = if (degrees == 0f) bmp else Bitmap.createBitmap(
        bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(degrees) }, true
    )
    return result.asImageBitmap()
}

// Muestra los datos de la cuenta y permite elegir una imagen con el selector de Android.
@Composable
private fun ProfileScreen(vm: AppViewModel, onLogout: () -> Unit) {
    val context = LocalContext.current
    val name by vm.userName.collectAsStateWithLifecycle()
    val rut by vm.userRut.collectAsStateWithLifecycle()
    val photoPath by vm.photoPath.collectAsStateWithLifecycle()
    val rol by vm.rolRed.collectAsStateWithLifecycle()
    val sinConexion by vm.sinConexion.collectAsStateWithLifecycle()
    var estadoConsulta by remember(rut) { mutableStateOf<String?>(null) }
    LaunchedEffect(rut) {
        val token = vm.tokenReservas() ?: return@LaunchedEffect
        estadoConsulta = "Verificando rol…"
        try {
            val confirmado = vm.consultarRol(token)
            if (token == vm.tokenReservas()) vm.actualizarRol(confirmado)
            estadoConsulta = null
        } catch (_: IOException) {
            estadoConsulta = "No se pudo consultar el rol. Revisa la conexión en «Reservas»."
        } catch (_: IllegalArgumentException) {
            estadoConsulta = "El servicio devolvió un rol desconocido."
        }
    }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }

    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }

    val bitmap by produceState<ImageBitmap?>(null, photoPath) {
        value = photoPath?.let { path ->
            withContext(Dispatchers.IO) { loadBitmap(path) }
        }
    }

    val preview by produceState<ImageBitmap?>(null, pendingUri) {
        value = pendingUri?.let { uri ->
            withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(
                        stream, null, BitmapFactory.Options().apply { inSampleSize = 4 }
                    )?.asImageBitmap()
                }
            }
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) pendingUri = uri }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AnimatedVisibility(visible, enter = fadeIn() + slideInVertically { it / 4 }) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(112.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .clickable {
                            picker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val img = bitmap
                    if (img != null) {
                        Image(
                            bitmap = img,
                            contentDescription = "Foto de perfil",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(Icons.Default.Person, null, Modifier.size(72.dp))
                    }
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.PhotoCamera, null,
                            Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text("Toca la foto para cambiarla", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(16.dp))

                Card(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxWidth().padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            name,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(estadoConsulta ?: when (rol) {
                            RolRed.DOCENTE -> "Docente"
                            RolRed.INSPECTOR -> "Inspector"
                            RolRed.SIN_ROL -> "Sin rol asignado"
                        }, style = MaterialTheme.typography.bodyLarge)
                        if (sinConexion) Text(
                            "Sin conexión con el servidor: se usan los datos guardados en este teléfono.",
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("RUT: $rut", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = onLogout) {
            Icon(Icons.AutoMirrored.Filled.Logout, null)
            Spacer(Modifier.width(8.dp))
            Text("Cerrar sesión")
        }
    }

    pendingUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingUri = null },
            title = { Text("¿Usar esta foto?") },
            text = {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val p = preview
                    if (p != null) {
                        Image(
                            bitmap = p,
                            contentDescription = "Vista previa",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(200.dp).clip(CircleShape)
                        )
                    } else {
                        Text("Cargando vista previa...")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.setProfilePhoto(uri)
                    pendingUri = null
                    Toast.makeText(context, "Foto de perfil actualizada", Toast.LENGTH_SHORT).show()
                }) { Text("Confirmar") }
            },
            dismissButton = {
                TextButton(onClick = { pendingUri = null }) { Text("Cancelar") }
            }
        )
    }
}

