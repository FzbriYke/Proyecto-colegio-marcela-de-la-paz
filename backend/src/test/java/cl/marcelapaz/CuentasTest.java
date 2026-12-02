package cl.marcelapaz;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

// Una prueba por método de las cuentas del servidor. Usan archivos temporales, sin Spring ni red.
class CuentasTest {
    @TempDir Path directorio;

    private Almacenes almacenes() {
        return new Almacenes(directorio.toString(), new ObjectMapper());
    }

    private Cuentas cuentas(Almacenes almacenes) {
        return new Cuentas(almacenes, new Roles(almacenes));
    }

    @Test
    void registraComoDocenteYRechazaRutOCorreoRepetidos() {
        var almacenes = almacenes();
        var cuentas = cuentas(almacenes);
        var sesion = cuentas.registrar("12.345.678-5", "Ana Pérez", "ANA@duocuc.cl", "Clave-segura1", null);
        assertEquals(Roles.Rol.DOCENTE, sesion.rol());
        assertEquals("123456785", sesion.rut());
        assertEquals("ana@duocuc.cl", sesion.correo());
        assertEquals(Roles.Rol.DOCENTE, new Roles(almacenes).consultar(sesion.token()));
        var mismoRut = assertThrows(ResponseStatusException.class,
            () -> cuentas.registrar("12345678-5", "Otra Persona", "otra@duocuc.cl", "Clave-segura1", null));
        assertEquals(409, mismoRut.getStatusCode().value());
        var mismoCorreo = assertThrows(ResponseStatusException.class,
            () -> cuentas.registrar("11.111.111-1", "Otra Persona", "ana@duocuc.cl", "Clave-segura1", null));
        assertEquals(409, mismoCorreo.getStatusCode().value());
        var rutInvalido = assertThrows(ResponseStatusException.class,
            () -> cuentas.registrar("12345678-9", "Otra Persona", "otra@duocuc.cl", "Clave-segura1", null));
        assertEquals(400, rutInvalido.getStatusCode().value());
    }

    @Test
    void entrarDevuelveLaMismaCredencialYRechazaClavesErroneas() {
        var cuentas = cuentas(almacenes());
        var registrada = cuentas.registrar("12345678-5", "Ana Pérez", "ana@duocuc.cl", "Clave-segura1", null);
        var sesion = cuentas.entrar(" Ana@duocuc.cl ", "Clave-segura1");
        assertEquals(registrada.token(), sesion.token());
        var error = assertThrows(ResponseStatusException.class, () -> cuentas.entrar("ana@duocuc.cl", "otra-clave-1"));
        assertEquals(401, error.getStatusCode().value());
        var inexistente = assertThrows(ResponseStatusException.class, () -> cuentas.entrar("nadie@duocuc.cl", "Clave-segura1"));
        assertEquals(401, inexistente.getStatusCode().value());
    }

    @Test
    void conservaLaCredencialAnteriorDeLaApp() {
        var cuentas = cuentas(almacenes());
        var anterior = UUID.randomUUID();
        var sesion = cuentas.registrar("12345678-5", "Ana Pérez", "ana@duocuc.cl", "Clave-segura1", anterior);
        assertEquals(anterior, sesion.token());
    }

    @Test
    void inspectorCambiaElRolPorRutYElDocenteNoPuede() {
        var almacenes = almacenes();
        var cuentas = cuentas(almacenes);
        var inspector = UUID.randomUUID();
        new ArchivoJson<>(directorio.resolve("roles.json"), Roles.Permiso[].class, new ObjectMapper())
            .guardar(List.of(new Roles.Permiso(Roles.huella(inspector), Roles.Rol.INSPECTOR)));
        var docente = cuentas.registrar("12345678-5", "Ana Pérez", "ana@duocuc.cl", "Clave-segura1", null);
        var prohibido = assertThrows(ResponseStatusException.class,
            () -> cuentas.asignarPorRut(docente.token(), "12.345.678-5", Roles.Rol.INSPECTOR));
        assertEquals(403, prohibido.getStatusCode().value());
        cuentas.asignarPorRut(inspector, "12.345.678-5", Roles.Rol.SIN_ROL);
        assertEquals(Roles.Rol.SIN_ROL, cuentas.entrar("ana@duocuc.cl", "Clave-segura1").rol());
        var sinCuenta = assertThrows(ResponseStatusException.class,
            () -> cuentas.asignarPorRut(inspector, "11.111.111-1", Roles.Rol.DOCENTE));
        assertEquals(404, sinCuenta.getStatusCode().value());
    }

    @Test
    void correoPrincipalQuedaComoInspectorPermanente() {
        var almacenes = almacenes();
        var cuentas = cuentas(almacenes);
        var principal = cuentas.registrar("11111111-1", "Fa Canova", Roles.CORREO_INSPECTOR_PRINCIPAL, "Clave-segura1", null);
        assertEquals(Roles.Rol.INSPECTOR, principal.rol());
        assertEquals(Roles.Rol.INSPECTOR, new Roles(almacenes).consultar(principal.token()));
        var otro = UUID.randomUUID();
        new Roles(almacenes).asignar(principal.token(), otro, Roles.Rol.INSPECTOR);
        var error = assertThrows(ResponseStatusException.class,
            () -> cuentas.asignarPorRut(otro, "11111111-1", Roles.Rol.DOCENTE));
        assertEquals(409, error.getStatusCode().value());
    }

    @Test
    void normalizaElRutSinPuntosNiGuion() {
        assertEquals("12345678K", Cuentas.normalizarRut("12.345.678-k"));
        assertEquals("", Cuentas.normalizarRut(null));
    }

    @Test
    void validaElDigitoVerificadorDelRut() {
        assertTrue(Cuentas.rutValido("123456785"));
        assertTrue(Cuentas.rutValido("111111111"));
        assertFalse(Cuentas.rutValido("123456786"));
        assertFalse(Cuentas.rutValido("1234"));
    }

    @Test
    void guardaLaClaveConSalYSoloCoincideConLaOriginal() {
        var primera = Cuentas.codificarClave("Clave-segura1");
        var segunda = Cuentas.codificarClave("Clave-segura1");
        assertNotEquals(primera, segunda);
        assertTrue(Cuentas.claveCoincide("Clave-segura1", primera));
        assertFalse(Cuentas.claveCoincide("clave-segura1", primera));
        assertFalse(Cuentas.claveCoincide("Clave-segura1", "texto-sin-formato"));
    }
}
