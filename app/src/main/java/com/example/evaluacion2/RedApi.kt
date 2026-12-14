package com.example.evaluacion2

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Representa una sala obtenida del catálogo Spring Boot.
internal data class SalaRemota(val id: String, val nombre: String, val capacidad: Int, val ubicacion: String)
// Representa un bloque remoto y si pertenece a la cuenta actual.
internal data class ReservaRemota(
    val id: String,
    val salaId: String,
    val sala: String,
    val fecha: String,
    val inicio: String,
    val fin: String,
    val propia: Boolean,
    val aprobada: Boolean,
    val rechazada: Boolean,
    val docenteNombre: String,
    val docenteRut: String,
    val motivoRechazo: String
)
internal data class CuentaRemota(val rut: String, val nombre: String, val correo: String, val rol: RolRed)
internal data class NotificacionRemota(
    val id: String, val titulo: String, val mensaje: String, val tipo: String,
    val reservaId: String, val creadoEn: String, val leida: Boolean
)

// Centraliza las URL y convierte las respuestas JSON en datos para Compose.
internal enum class RolRed { DOCENTE, INSPECTOR, SIN_ROL }

// Respuesta del servidor al registrar o abrir sesión: la credencial interna y el rol vigente.
internal data class SesionRemota(val token: String, val rut: String, val nombre: String, val correo: String, val rol: RolRed)

internal object RedApi {
    // Consulta el rol que el servidor asignó a esta cuenta.
    suspend fun rol(token: String): RolRed = RolRed.valueOf(
        request(BuildConfig.SALAS_URL + "/api/salas/rol", token = token).trim().removeSurrounding("\"")
    )

    suspend fun registrarDocente(token: String): RolRed = RolRed.valueOf(
        request(BuildConfig.SALAS_URL + "/api/salas/rol/docente", method = "POST", token = token)
            .trim().removeSurrounding("\"")
    )

    // El Inspector cambia el rol de una persona escribiendo su RUT.
    suspend fun asignarRolPorRut(rut: String, rol: RolRed, token: String) {
        request(BuildConfig.SALAS_URL + "/api/cuentas/rol", "PUT",
            JSONObject().put("rut", rut).put("rol", rol.name), token)
    }

    // Abre sesión en el servidor. Falla con 401 si el correo o la contraseña no coinciden.
    suspend fun entrar(correo: String, clave: String): SesionRemota = sesion(
        request(BuildConfig.SALAS_URL + "/api/cuentas/login", "POST",
            JSONObject().put("correo", correo).put("clave", clave), lecturaMs = ESPERA_CUENTAS)
    )

    // Lista las cuentas registradas; el servidor exige el rol Inspector.
    suspend fun cuentas(token: String): List<CuentaRemota> = array(BuildConfig.SALAS_URL + "/api/cuentas", token).map {
        CuentaRemota(it.getString("rut"), it.getString("nombre"), it.getString("correo"), RolRed.valueOf(it.getString("rol")))
    }

    // Crea la cuenta en el servidor. La credencial opcional conserva el rol de una cuenta que ya existía en el teléfono.
    suspend fun registrarCuenta(rut: String, nombre: String, correo: String, clave: String, credencial: String? = null): SesionRemota {
        val cuerpo = JSONObject().put("rut", rut).put("nombre", nombre).put("correo", correo).put("clave", clave)
        credencial?.let { cuerpo.put("credencial", it) }
        return sesion(request(BuildConfig.SALAS_URL + "/api/cuentas/registro", "POST", cuerpo, lecturaMs = ESPERA_CUENTAS))
    }

    // Despierta el servicio de Render mientras la persona escribe sus datos. Ignora cualquier fallo.
    suspend fun despertar() {
        try {
            request(BuildConfig.SALAS_URL + "/api/health")
        } catch (_: Exception) {
        }
    }

    private const val ESPERA_CUENTAS = 20_000

    private fun sesion(texto: String): SesionRemota {
        val json = JSONObject(texto)
        return SesionRemota(json.getString("token"), json.getString("rut"), json.getString("nombre"),
            json.getString("correo"), RolRed.valueOf(json.getString("rol")))
    }

    // Distingue las direcciones de demostración local de un servidor HTTPS público.
    val usaRedLocal = listOf(BuildConfig.SALAS_URL, BuildConfig.RESERVAS_URL).any { url ->
        val host = URI(url).host.orEmpty()
        host == "localhost" || host.startsWith("127.") || host.startsWith("10.") ||
            host.startsWith("192.168.") || host.endsWith(".local") ||
            (host.startsWith("172.") && (host.split('.').getOrNull(1)?.toIntOrNull() ?: -1) in 16..31)
    }

    // Consulta el catálogo del microservicio de salas.
    suspend fun salas(): List<SalaRemota> = array(BuildConfig.SALAS_URL + "/api/salas").map {
        SalaRemota(it.getString("id"), it.getString("nombre"), it.getInt("capacidad"), it.getString("ubicacion"))
    }

    // Envía el token opcional para distinguir las reservas de la cuenta actual.
    suspend fun reservas(token: String?): List<ReservaRemota> = array(BuildConfig.RESERVAS_URL + "/api/reservas", token).map {
        ReservaRemota(it.getString("id"), it.getString("salaId"), it.getString("sala"), it.getString("fecha"),
            it.getString("inicio"), it.getString("fin"), it.getBoolean("propia"),
            it.optBoolean("aprobada", true), it.optBoolean("rechazada"),
            it.optString("docenteNombre", ""), it.optString("docenteRut", ""), it.optString("motivoRechazo", ""))
    }

    suspend fun notificaciones(token: String): List<NotificacionRemota> =
        array(BuildConfig.RESERVAS_URL + "/api/notificaciones", token).map {
            NotificacionRemota(it.getString("id"), it.getString("titulo"), it.getString("mensaje"),
                it.getString("tipo"), it.optString("reservaId", ""), it.getString("creadoEn"), it.getBoolean("leida"))
        }

    suspend fun marcarNotificacionLeida(id: String, token: String) {
        request(BuildConfig.RESERVAS_URL + "/api/notificaciones/$id/leida", "PUT", token = token)
    }

    // Envía el alta o la edición con la credencial del inspector.
    suspend fun guardarSala(id: String?, nombre: String, capacidad: Int, ubicacion: String, token: String) {
        val ruta = if (id == null) "/api/salas" else "/api/salas/$id"
        request(BuildConfig.SALAS_URL + ruta, if (id == null) "POST" else "PUT",
            JSONObject().put("nombre", nombre).put("capacidad", capacidad).put("ubicacion", ubicacion), token)
    }

    suspend fun eliminarSala(id: String, token: String) {
        request(BuildConfig.SALAS_URL + "/api/salas/$id", "DELETE", token = token)
    }

    // Envía el identificador de sala, la fecha y el bloque al servicio de reservas.
    suspend fun reservar(
        salaId: String,
        fecha: String,
        inicio: String,
        fin: String,
        token: String,
        docenteNombre: String,
        docenteRut: String,
        id: String? = null
    ) {
        val ruta = if (id == null) "/api/reservas" else "/api/reservas/$id"
        request(BuildConfig.RESERVAS_URL + ruta, if (id == null) "POST" else "PUT",
            JSONObject().put("salaId", salaId).put("fecha", fecha).put("inicio", inicio).put("fin", fin)
                .put("docenteNombre", docenteNombre).put("docenteRut", docenteRut), token)
    }

    suspend fun resolverReserva(id: String, aprobar: Boolean, token: String, motivo: String? = null) {
        val accion = if (aprobar) "aprobar" else "rechazar"
        val cuerpo = if (aprobar) null else JSONObject().put("motivo", motivo.orEmpty())
        request(BuildConfig.RESERVAS_URL + "/api/reservas/$id/$accion", "PUT", body = cuerpo, token = token)
    }

    // Solicita la cancelación con la credencial de quien creó la reserva.
    suspend fun cancelar(id: String, token: String) {
        request(BuildConfig.RESERVAS_URL + "/api/reservas/$id", "DELETE", token = token)
    }

    // Convierte la respuesta del servidor en una lista de objetos JSON.
    private suspend fun array(url: String, token: String? = null): List<JSONObject> {
        val result = JSONArray(request(url, token = token))
        return List(result.length()) { result.getJSONObject(it) }
    }

    // Ejecuta HTTP en segundo plano y traduce los errores HTTP a mensajes para la interfaz.
    private suspend fun request(
        url: String,
        method: String = "GET",
        body: JSONObject? = null,
        token: String? = null,
        lecturaMs: Int? = null
    ): String =
        withContext(Dispatchers.IO) {
            val connection = URI(url).toURL().openConnection() as HttpURLConnection
            try {
                connection.requestMethod = method
                connection.connectTimeout = 5000
                // Render puede estar iniciando el servicio cuando llega la primera solicitud.
                connection.readTimeout = lecturaMs ?: if (connection is HttpsURLConnection) 60_000 else 6000
                connection.setRequestProperty("Accept", "application/json")
                token?.let { connection.setRequestProperty("X-Reserva-Token", it) }
                if (body != null) {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                }
                val status = connection.responseCode
                if (status !in 200..299) {
                    val error = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val message = runCatching { JSONObject(error).optString("message") }.getOrNull()
                    throw ApiException(message?.takeIf { it.isNotBlank() } ?: "Error del servicio (HTTP $status)", status)
                }
                connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }
}

// Error devuelto por el servidor. El código HTTP permite distinguir una clave incorrecta de un servidor caído.
internal class ApiException(message: String, val status: Int = 0) : IOException(message)





