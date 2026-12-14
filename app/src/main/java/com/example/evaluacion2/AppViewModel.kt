package com.example.evaluacion2

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.security.MessageDigest
import java.io.IOException
import java.util.UUID

// Coordina la sesión y las operaciones de los flujos que se guardan en el dispositivo.
class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val db = AppDatabase.get(app)
    private val prefs = app.getSharedPreferences("session", Context.MODE_PRIVATE)

    private val _startRoute = MutableStateFlow<String?>(null)
    val startRoute: StateFlow<String?> = _startRoute.asStateFlow()

    private val _rolRed = MutableStateFlow(RolRed.SIN_ROL)
    internal val rolRed = _rolRed.asStateFlow()
    // Es verdadero cuando el servidor no respondió y la app usa los datos guardados en el teléfono.
    private val _sinConexion = MutableStateFlow(false)
    internal val sinConexion = _sinConexion.asStateFlow()
    // Solo el servicio de salas determina qué rol tiene la cuenta en red.
    internal fun actualizarRol(rol: RolRed) {
        _rolRed.value = rol
    }

    private val _userName = MutableStateFlow("")
    val userName: StateFlow<String> = _userName.asStateFlow()

    private val _userRut = MutableStateFlow("")
    val userRut: StateFlow<String> = _userRut.asStateFlow()

    private val _photoPath = MutableStateFlow<String?>(null)
    val photoPath: StateFlow<String?> = _photoPath.asStateFlow()

    // Recupera la cuenta al reiniciar la app. Si ya no existe, vuelve al ingreso.
    init {
        viewModelScope.launch {
            val id = prefs.getInt("userId", -1)
            val user = if (id != -1) db.userDao().findById(id) else null

            if (user != null) {
                _userName.value = user.name
                _userRut.value = user.rut
                _photoPath.value = loadPhotoPath()
                _startRoute.value = "home"
            } else {
                prefs.edit().remove("userId").remove("userName").apply()
                _startRoute.value = "login"
            }
        }
    }

    // Despierta el servidor de Render en segundo plano para que el ingreso no espere el arranque.
    init {
        viewModelScope.launch { RedApi.despertar() }
    }

    // Recupera la foto guardada solo si el archivo aún existe.
    private fun loadPhotoPath(): String? {
        val id = prefs.getInt("userId", -1)
        if (id == -1) return null
        return prefs.getString("photo_$id", null)?.takeIf { File(it).exists() }
    }

    // Calcula el SHA-256 usado para comparar contraseñas en la base de cuentas local.
    private fun hash(p: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(p.toByteArray())
            .joinToString("") { "%02x".format(it) }

    // Crea la cuenta local y copia sus adjuntos al almacenamiento interno.
    fun register(
        name: String,
        rut: String,
        email: String,
        pass: String,
        docs: List<PickedDoc>,
        onResult: (String?) -> Unit
    ) {
        viewModelScope.launch {
            val mail = email.trim().lowercase()
            val cleanRut = Validators.formatRut(rut)

            if (db.userDao().findByRut(cleanRut) != null) {
                onResult("Ese RUT ya está registrado")
                return@launch
            }
            if (db.userDao().findByEmail(mail) != null) {
                onResult("Ese correo ya está registrado")
                return@launch
            }

            // La credencial se crea aquí para que coincida aunque la respuesta del servidor se pierda.
            val credencial = UUID.randomUUID().toString()
            val remota = try {
                RedApi.registrarCuenta(cleanRut, name.trim(), mail, pass, credencial)
            } catch (e: ApiException) {
                if (!esServidorNoDisponible(e)) {
                    onResult(e.message)
                    return@launch
                }
                null
            } catch (_: IOException) {
                null
            }

            val userId = db.userDao().insert(
                User(name = name.trim(), rut = cleanRut, email = mail, passwordHash = hash(pass))
            ).toInt()
            if (remota != null) {
                guardarDatosRemotos(userId, remota)
            } else {
                // Sin servidor: la cuenta queda en el teléfono y se sube al próximo ingreso con conexión.
                prefs.edit()
                    .putString("reservas_token_$userId", credencial)
                    .putString("rol_$userId", RolRed.DOCENTE.name)
                    .putBoolean("docente_pendiente_$userId", true)
                    .apply()
            }

            withContext(Dispatchers.IO) {
                val ctx = getApplication<Application>()
                val dir = File(ctx.filesDir, "docs/$userId").apply { mkdirs() }
                docs.forEach { doc ->
                    try {
                        val dest = File(dir, "${System.currentTimeMillis()}_${doc.name}")
                        ctx.contentResolver.openInputStream(doc.uri)?.use { input ->
                            dest.outputStream().use { output -> input.copyTo(output) }
                        }
                        val mime = ctx.contentResolver.getType(doc.uri) ?: "application/octet-stream"
                        db.fileDao().insert(
                            StoredFile(
                                ownerId = userId,
                                displayName = doc.name,
                                path = dest.absolutePath,
                                mimeType = mime,
                                sizeBytes = dest.length()
                            )
                        )
                    } catch (e: Exception) {
                    }
                }
            }
            onResult(null)
        }
    }

    // Abre sesión contra el servidor. Si no responde, usa la cuenta guardada en el teléfono.
    fun login(email: String, pass: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            val mail = email.trim().lowercase()
            val local = db.userDao().findByEmail(mail)
            val coincidente = local?.takeIf { it.passwordHash == hash(pass) }
            var remota: SesionRemota? = null
            var sinRed = false
            try {
                remota = RedApi.entrar(mail, pass)
            } catch (e: ApiException) {
                when {
                    esServidorNoDisponible(e) -> sinRed = true
                    // Cuenta creada sin conexión o antes de existir el servidor: se sube con su credencial.
                    e.status == 401 && coincidente != null && !prefs.getBoolean("en_servidor_${coincidente.id}", false) -> {
                        try {
                            remota = RedApi.registrarCuenta(
                                coincidente.rut, coincidente.name, coincidente.email, pass, tokenReservas(coincidente.id)
                            )
                        } catch (e2: ApiException) {
                            if (esServidorNoDisponible(e2)) {
                                sinRed = true
                            } else {
                                onResult(e2.message)
                                return@launch
                            }
                        } catch (_: IOException) {
                            sinRed = true
                        }
                    }
                    // El servidor no conoce este correo (p. ej. lo editó un Inspector en el teléfono): vale la cuenta local.
                    e.status == 401 && coincidente != null -> Unit
                    else -> {
                        onResult(e.message ?: "Correo o contraseña incorrectos")
                        return@launch
                    }
                }
            } catch (_: IOException) {
                sinRed = true
            }

            val sesionRemota = remota
            if (sesionRemota != null) {
                val rutLocal = Validators.formatRut(sesionRemota.rut)
                val existente = local ?: db.userDao().findByRut(rutLocal)
                val id = try {
                    if (existente != null) {
                        db.userDao().update(
                            existente.copy(name = sesionRemota.nombre, rut = rutLocal, email = sesionRemota.correo, passwordHash = hash(pass))
                        )
                        existente.id
                    } else {
                        db.userDao().insert(
                            User(name = sesionRemota.nombre, rut = rutLocal, email = sesionRemota.correo, passwordHash = hash(pass))
                        ).toInt()
                    }
                } catch (_: Exception) {
                    onResult("No se pudo guardar la cuenta en este teléfono")
                    return@launch
                }
                guardarDatosRemotos(id, sesionRemota)
                _sinConexion.value = false
                abrirSesion(id, sesionRemota.nombre, rutLocal, sesionRemota.rol)
                onResult(null)
                return@launch
            }

            if (coincidente == null) {
                onResult(
                    if (sinRed && local == null) "Sin conexión con el servidor y esta cuenta no está guardada en este teléfono."
                    else "Correo o contraseña incorrectos"
                )
                return@launch
            }
            _sinConexion.value = sinRed
            abrirSesion(coincidente.id, coincidente.name, coincidente.rut, rolGuardado(prefs.getString("rol_${coincidente.id}", null)))
            onResult(null)
        }
    }

    // Guarda la credencial, el rol y la marca de que la cuenta ya existe en el servidor.
    private fun guardarDatosRemotos(id: Int, sesion: SesionRemota) {
        prefs.edit()
            .putString("reservas_token_$id", sesion.token)
            .putBoolean("en_servidor_$id", true)
            .putString("rol_$id", sesion.rol.name)
            .remove("docente_pendiente_$id")
            .apply()
    }

    // Deja la sesión activa y muestra los datos de la cuenta en pantalla.
    private fun abrirSesion(id: Int, nombre: String, rut: String, rol: RolRed) {
        actualizarRol(rol)
        prefs.edit().putInt("userId", id).putString("userName", nombre).apply()
        _userName.value = nombre
        _userRut.value = rut
        _photoPath.value = loadPhotoPath()
    }

    // Genera una credencial aleatoria por cuenta local para cancelar reservas propias en red.
    internal fun tokenReservas(): String? {
        val id = prefs.getInt("userId", -1)
        if (id == -1) return null
        return tokenReservas(id)
    }

    internal fun tokenReservas(id: Int): String {
        val clave = "reservas_token_$id"
        return prefs.getString(clave, null) ?: java.util.UUID.randomUUID().toString().also {
            prefs.edit().putString(clave, it).apply()
        }
    }

    internal fun recargarNotificaciones(onResult: (List<NotificacionRemota>?, String?) -> Unit) {
        viewModelScope.launch {
            val token = tokenReservas()
            if (token == null) {
                onResult(null, "Inicia sesión para consultar tus notificaciones.")
                return@launch
            }
            try {
                onResult(RedApi.notificaciones(token), null)
            } catch (e: Exception) {
                onResult(null, e.message ?: "No se pudieron cargar las notificaciones.")
            }
        }
    }

    internal fun marcarNotificacionLeida(id: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            val token = tokenReservas()
            if (token == null) {
                onResult("Inicia sesión para actualizar la notificación.")
                return@launch
            }
            try {
                RedApi.marcarNotificacionLeida(id, token)
                onResult(null)
            } catch (e: Exception) {
                onResult(e.message ?: "No se pudo actualizar la notificación.")
            }
        }
    }

    // Consulta el rol al servidor y lo guarda. Si el servidor no responde, devuelve el último rol conocido.
    internal suspend fun consultarRol(token: String): RolRed {
        val id = prefs.getInt("userId", -1)
        val pendiente = "docente_pendiente_$id"
        val rol = try {
            if (id == -1 || token != tokenReservas(id) || !prefs.getBoolean(pendiente, false)) {
                RedApi.rol(token)
            } else {
                RedApi.registrarDocente(token).also { prefs.edit().remove(pendiente).apply() }
            }
        } catch (e: IOException) {
            if (id != -1 && esServidorNoDisponible(e)) {
                _sinConexion.value = true
                return rolGuardado(prefs.getString("rol_$id", null))
            }
            throw e
        }
        if (id != -1) prefs.edit().putString("rol_$id", rol.name).apply()
        _sinConexion.value = false
        return rol
    }

    // Limpia la sesión activa y los datos de perfil que se muestran en pantalla.
    fun logout() {
        actualizarRol(RolRed.SIN_ROL)
        _sinConexion.value = false
        prefs.edit().remove("userId").remove("userName").apply()
        _userName.value = ""
        _userRut.value = ""
        _photoPath.value = null
    }

    // Copia la imagen elegida y conserva su ruta para el siguiente ingreso.
    fun setProfilePhoto(uri: Uri) {
        val ctx = getApplication<Application>()
        val id = prefs.getInt("userId", -1)
        if (id == -1) return
        viewModelScope.launch(Dispatchers.IO) {
            val dest = File(ctx.filesDir, "profile_${id}_${System.currentTimeMillis()}.jpg")
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: return@launch

            prefs.getString("photo_$id", null)?.let { File(it).delete() }

            prefs.edit().putString("photo_$id", dest.absolutePath).apply()
            _photoPath.value = dest.absolutePath
        }
    }
    // --- GESTIÓN DE SALAS Y SOLICITUDES ---

    // Escucha los cambios de Room y actualiza la lista de salas locales.
    val salas: kotlinx.coroutines.flow.StateFlow<List<Sala>> =
        db.salaDao().observeAll().stateIn(
            scope = viewModelScope,
            started = kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // Escucha los cambios de Room y actualiza la lista de solicitudes locales.
    val solicitudes: kotlinx.coroutines.flow.StateFlow<List<SolicitudSala>> =
        db.solicitudDao().observeAll().stateIn(
            scope = viewModelScope,
            started = kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // --- MODO SIN CONEXIÓN ---

    // Verdadero cuando el teléfono tiene internet. Android avisa cada vez que cambia.
    internal val enLinea: StateFlow<Boolean> = observarInternet(app)
        .stateIn(viewModelScope, SharingStarted.Eagerly, app.hayInternet())

    // Las pantallas usan los datos guardados en el teléfono si no hay internet o si el servidor no responde.
    internal val modoLocal: StateFlow<Boolean> = combine(enLinea, _sinConexion) { conInternet, servidorCaido ->
        !conInternet || servidorCaido
    }.stateIn(viewModelScope, SharingStarted.Eagerly, !app.hayInternet())

    // Solicitudes de esta cuenta guardadas en el teléfono que todavía no llegan al servidor.
    internal val pendientesDeEnvio: StateFlow<Int> =
        combine(db.solicitudDao().observeAll(), _userRut) { lista, rut ->
            lista.count { it.pendienteSubida && it.errorSubida.isEmpty() && !it.rechazada && it.docenteRut == rut }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    private val envioEnCurso = Mutex()

    // Mientras haya internet: confirma el servidor, actualiza las salas y sube lo que quedó guardado.
    // Repite cada 20 segundos solo si hay algo pendiente o el servidor no respondió.
    init {
        viewModelScope.launch {
            enLinea.collectLatest { conectado ->
                if (!conectado) return@collectLatest
                var primera = true
                while (true) {
                    if (primera || _sinConexion.value || hayPendientesDeEnvio()) cicloDeSincronizacion()
                    primera = false
                    delay(20_000)
                }
            }
        }
    }

    private suspend fun hayPendientesDeEnvio(): Boolean {
        val rut = _userRut.value
        return rut.isNotBlank() && db.solicitudDao().pendientesDeSubida(rut).isNotEmpty()
    }

    private suspend fun cicloDeSincronizacion() {
        val token = tokenReservas() ?: return
        val rol = try {
            consultarRol(token)
        } catch (cancelado: CancellationException) {
            throw cancelado
        } catch (_: Exception) {
            return
        }
        // Si el servidor no respondió, consultarRol dejó la marca de «sin conexión» y se reintenta después.
        if (_sinConexion.value || token != tokenReservas()) return
        actualizarRol(rol)
        sincronizarSalasDesdeNube { }
        if (rol == RolRed.DOCENTE) subirSolicitudesPendientes(token)
    }

    // Envía al servidor las solicitudes creadas sin conexión. Las aceptadas se quitan del teléfono porque
    // pasan a verse en la lista en red. Si el servidor las rechaza, quedan marcadas con el motivo.
    private suspend fun subirSolicitudesPendientes(token: String) {
        if (!envioEnCurso.tryLock()) return
        try {
            val dao = db.solicitudDao()
            val pendientes = dao.pendientesDeSubida(_userRut.value)
            if (pendientes.isEmpty()) return
            val remotas = RedApi.salas()
            for (solicitud in pendientes) {
                val remota = remotas.firstOrNull {
                    normalizarNombreSala(it.nombre) == normalizarNombreSala(solicitud.salaNombre)
                }
                if (remota == null) {
                    dao.update(solicitud.copy(errorSubida = "La sala ya no existe en el servidor."))
                    continue
                }
                try {
                    RedApi.reservar(
                        remota.id, solicitud.fecha, solicitud.horaInicio, solicitud.horaFin,
                        token, solicitud.docenteNombre, solicitud.docenteRut
                    )
                    dao.delete(solicitud)
                } catch (cancelado: CancellationException) {
                    throw cancelado
                } catch (fallo: ApiException) {
                    // Un error del servidor o de credenciales no es culpa de la solicitud: se reintenta luego.
                    if (fallo.status >= 500 || fallo.status == 401 || fallo.status == 403) return
                    dao.update(solicitud.copy(errorSubida = fallo.message ?: "El servidor rechazó la solicitud."))
                } catch (_: IOException) {
                    _sinConexion.value = true
                    return
                }
            }
        } catch (cancelado: CancellationException) {
            throw cancelado
        } catch (fallo: IOException) {
            if (esServidorNoDisponible(fallo)) _sinConexion.value = true
        } finally {
            envioEnCurso.unlock()
        }
    }

    // Copia el catálogo de Neon a Room, actualiza capacidades y conserva las solicitudes locales.
    internal fun sincronizarSalasDesdeNube(onResult: (String?) -> Unit) {
        viewModelScope.launch {
            try {
                val remotas = RedApi.salas()
                if (remotas.isEmpty()) {
                    onResult("La nube no devolvió salas; no se modificó el catálogo local.")
                    return@launch
                }
                db.withTransaction {
                    val salaDao = db.salaDao()
                    val nombresNube = remotas.map { normalizarNombreSala(it.nombre) }.toSet()
                    remotas.forEach { remota ->
                        val nombre = remota.nombre.trim()
                        val existente = salaDao.findByNombre(nombre)
                        if (existente == null) {
                            salaDao.insert(Sala(
                                nombre = nombre,
                                capacidad = remota.capacidad,
                                ubicacion = remota.ubicacion
                            ))
                        } else {
                            salaDao.update(existente.copy(
                                nombre = nombre,
                                capacidad = remota.capacidad,
                                ubicacion = remota.ubicacion
                            ))
                        }
                    }
                    // Retira salas que ya no están en la nube solo si no guardan solicitudes locales.
                    salaDao.listAll().filter { normalizarNombreSala(it.nombre) !in nombresNube }
                        .forEach { local ->
                            if (!db.solicitudDao().tieneSolicitudes(local.id)) salaDao.delete(local)
                        }
                }
                onResult(null)
            } catch (fallo: ApiException) {
                onResult(fallo.message ?: "No se pudieron sincronizar las salas.")
            } catch (fallo: Exception) {
                onResult("No se pudieron sincronizar las salas. Revisa tu conexión.")
            }
        }
    }

    private fun normalizarNombreSala(nombre: String): String =
        nombre.trim().replace(Regex("\\s+"), " ").lowercase()

    internal fun cuentas() = db.userDao().observeAll()

    internal suspend fun editarCuenta(id: Int, nombre: String, correo: String): String? {
        if (_rolRed.value != RolRed.INSPECTOR) return "Esta acción requiere el rol Inspector."
        val nombreLimpio = nombre.trim()
        val correoLimpio = correo.trim().lowercase()
        if (nombreLimpio.isBlank()) return "Ingresa el nombre de la cuenta."
        Validators.email(correoLimpio)?.let { return it }
        return db.withTransaction {
            val dao = db.userDao()
            val cuenta = dao.findById(id) ?: return@withTransaction "La cuenta ya no existe."
            val otra = dao.findByEmail(correoLimpio)
            if (otra != null && otra.id != id) return@withTransaction "Ese correo ya está registrado."
            dao.update(cuenta.copy(name = nombreLimpio, email = correoLimpio))
            if (prefs.getInt("userId", -1) == id) {
                prefs.edit().putString("userName", nombreLimpio).apply()
                _userName.value = nombreLimpio
            }
            null
        }
    }

    // Valida el nombre y la capacidad antes de insertar una sala local.
    fun guardarSala(
        sala: Sala?,
        nombre: String,
        capacidad: Int,
        ubicacion: String,
        onResult: (String?) -> Unit
    ) {
        viewModelScope.launch {
            if (_rolRed.value != RolRed.INSPECTOR) {
                onResult("Solo los inspectores pueden gestionar salas.")
                return@launch
            }
            val cleanNombre = nombre.trim()
            if (cleanNombre.isEmpty()) {
                onResult("Ingresa el nombre de la sala")
                return@launch
            }
            if (capacidad <= 0 && !(capacidad == 0 && sala?.capacidad == 0)) {
                onResult("La capacidad debe ser mayor a 0")
                return@launch
            }
            val error = db.withTransaction {
                val dao = db.salaDao()
                val existente = dao.findByNombre(cleanNombre)
                if (existente != null && existente.id != sala?.id) {
                    return@withTransaction "Ya existe una sala con ese nombre"
                }
                val ubicacionLimpia = ubicacion.trim().ifEmpty { "Sin ubicación especificada" }
                if (sala == null) {
                    dao.insert(Sala(nombre = cleanNombre, capacidad = capacidad, ubicacion = ubicacionLimpia))
                } else {
                    val actual = dao.findById(sala.id) ?: return@withTransaction "La sala ya no existe."
                    dao.update(actual.copy(nombre = cleanNombre, capacidad = capacidad, ubicacion = ubicacionLimpia))
                }
                null
            }
            onResult(error)
        }
    }

    fun restablecerSala(id: Int, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            if (_rolRed.value != RolRed.INSPECTOR) {
                onResult("Solo los inspectores pueden restablecer una sala.")
                return@launch
            }
            val error = db.withTransaction {
                val dao = db.salaDao()
                val sala = dao.findById(id) ?: return@withTransaction "La sala ya no existe."
                val ahora = horaEscuela()
                val aprobadas = db.solicitudDao().aprobadasPorSala(id)
                if (estadoSalaLocal(aprobadas, ahora, sala.restablecidaEn) != EstadoSalaLocal.TERMINADA) {
                    return@withTransaction "Solo se puede restablecer una sala terminada."
                }
                dao.update(sala.copy(restablecidaEn = ahora.toString()))
                null
            }
            onResult(error)
        }
    }

    // Borra del catálogo local la sala elegida.
    fun eliminarSala(sala: Sala) {
        viewModelScope.launch {
            if (_rolRed.value == RolRed.INSPECTOR) db.salaDao().delete(sala)
        }
    }

    // Valida el formato del RUT y busca la cuenta registrada en este dispositivo.
    fun verificarDocentePorRut(
        rutInput: String,
        onResult: (docente: User?, error: String?) -> Unit
    ) {
        viewModelScope.launch {
            val rutError = Validators.rut(rutInput)
            if (rutError != null) {
                onResult(null, rutError)
                return@launch
            }
            val formattedRut = Validators.formatRut(rutInput)
            val docente = db.userDao().findByRut(formattedRut)
            if (docente == null) {
                onResult(null, "El RUT $formattedRut no está registrado como docente")
            } else {
                onResult(docente, null)
            }
        }
    }

    // Crea una solicitud local después de comprobar el RUT y los cruces de hora.
    fun crearSolicitud(
        sala: Sala,
        rutInput: String,
        fecha: LocalDate,
        horaInicio: String,
        horaFin: String,
        solicitud: SolicitudSala? = null,
        onResult: (String?) -> Unit
    ) {
        viewModelScope.launch {
            val puedeGuardar = if (solicitud == null) {
                _rolRed.value == RolRed.DOCENTE && Validators.formatRut(rutInput) == _userRut.value
            } else {
                _rolRed.value == RolRed.INSPECTOR
            }
            if (!puedeGuardar) {
                onResult("Tu cuenta no tiene permiso para guardar esta solicitud.")
                return@launch
            }
            // 1. Verificar RUT del docente
            val docente = if (solicitud == null) {
                Validators.rut(rutInput)?.let {
                    onResult(it)
                    return@launch
                }
                db.userDao().findByRut(Validators.formatRut(rutInput)) ?: run {
                    onResult("RUT no verificado: el docente no está registrado en el sistema")
                    return@launch
                }
            } else {
                null
            }

            errorHorarioReserva(horaInicio, horaFin)?.let {
                onResult(it)
                return@launch
            }

            val error = db.withTransaction {
                val dao = db.solicitudDao()
                val salaActual = db.salaDao().findById(sala.id)
                    ?: return@withTransaction "La sala ya no existe."
                val anterior = solicitud?.let { dao.findById(it.id) }
                if (solicitud != null && anterior == null) return@withTransaction "La solicitud ya no existe."
                if (anterior?.rechazada == true) return@withTransaction "La solicitud ya fue rechazada."
                val rutDocente = anterior?.docenteRut ?: checkNotNull(docente).rut
                if (dao.buscarDuplicada(
                        rutDocente, salaActual.id, fecha.toString(), horaInicio, horaFin, anterior?.id ?: 0
                    ) != null) {
                    return@withTransaction "Ya existe una solicitud igual para esa sala, fecha y horario."
                }
                if (dao.hayCruceAprobado(sala.id, fecha.toString(), horaInicio, horaFin, anterior?.id ?: 0)) {
                    return@withTransaction "La sala ya está reservada en ese bloque horario."
                }

                val nueva = SolicitudSala(
                    id = anterior?.id ?: 0,
                    salaId = salaActual.id,
                    salaNombre = salaActual.nombre,
                    docenteNombre = anterior?.docenteNombre ?: checkNotNull(docente).name,
                    docenteRut = rutDocente,
                    horaInicio = horaInicio,
                    horaFin = horaFin,
                    fecha = fecha.toString(),
                    aprobada = anterior?.aprobada ?: false,
                    // Una solicitud nueva queda en cola para subirse; al editarla se conserva el estado y se reintenta.
                    pendienteSubida = anterior?.pendienteSubida ?: true,
                    errorSubida = ""
                )
                if (solicitud == null) dao.insert(nueva)
                else if (dao.update(nueva) == 0) return@withTransaction "La solicitud ya no existe."
                null
            }
            onResult(error)
        }
    }

    fun resolverSolicitud(id: Int, aprobar: Boolean, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            if (_rolRed.value != RolRed.INSPECTOR) {
                onResult("Solo un Inspector puede resolver solicitudes.")
                return@launch
            }
            val error = db.withTransaction {
                val dao = db.solicitudDao()
                val solicitud = dao.findById(id) ?: return@withTransaction "La solicitud ya no existe."
                if (solicitud.aprobada || solicitud.rechazada) return@withTransaction "La solicitud ya fue resuelta."
                if (aprobar) {
                    if (db.salaDao().findById(solicitud.salaId) == null) return@withTransaction "La sala ya no existe."
                    if (dao.hayCruceAprobado(solicitud.salaId, solicitud.fecha, solicitud.horaInicio, solicitud.horaFin, id)) {
                        return@withTransaction "Ya hay una reserva aprobada para esta sala en ese horario."
                    }
                }
                dao.update(solicitud.copy(aprobada = aprobar, rechazada = !aprobar))
                null
            }
            onResult(error)
        }
    }

    // Elimina la solicitud de la base de datos local.
    fun eliminarSolicitud(solicitud: SolicitudSala) {
        viewModelScope.launch {
            if (_rolRed.value == RolRed.INSPECTOR ||
                (_rolRed.value == RolRed.DOCENTE && solicitud.docenteRut == _userRut.value)
            ) {
                db.solicitudDao().delete(solicitud)
            }
        }
    }













}


