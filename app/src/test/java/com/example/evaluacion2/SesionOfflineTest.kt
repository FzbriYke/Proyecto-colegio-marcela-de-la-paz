package com.example.evaluacion2

import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Una prueba por método: deciden cuándo la app usa los datos guardados en el teléfono.
class SesionOfflineTest {
    @Test
    fun tratarComoCaidoElServidorSinRedOConErrorDelServidor() {
        assertTrue(esServidorNoDisponible(SocketTimeoutException()))
        assertTrue(esServidorNoDisponible(ApiException("Render está iniciando", 503)))
        assertFalse(esServidorNoDisponible(ApiException("Correo o contraseña incorrectos", 401)))
        assertFalse(esServidorNoDisponible(IllegalStateException()))
    }

    @Test
    fun recuperaElRolGuardadoYSinDatosQuedaSinRol() {
        assertEquals(RolRed.DOCENTE, rolGuardado("DOCENTE"))
        assertEquals(RolRed.INSPECTOR, rolGuardado("INSPECTOR"))
        assertEquals(RolRed.SIN_ROL, rolGuardado(null))
        assertEquals(RolRed.SIN_ROL, rolGuardado("ADMIN"))
    }
}
