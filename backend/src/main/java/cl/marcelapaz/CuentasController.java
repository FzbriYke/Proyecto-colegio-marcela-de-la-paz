package cl.marcelapaz;

import java.util.UUID;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@Profile("salas")
@RestController
// Cuentas de las personas: registro, ingreso y cambio de rol por RUT.
@RequestMapping("/api/cuentas")
class CuentasController {
    record NuevaCuenta(String rut, String nombre, String correo, String clave, UUID credencial) {}
    record Ingreso(String correo, String clave) {}
    record CambioRolRut(String rut, Roles.Rol rol) {}

    private final Cuentas cuentas;

    CuentasController(Cuentas cuentas) {
        this.cuentas = cuentas;
    }

    @PostMapping("/registro")
    @ResponseStatus(HttpStatus.CREATED)
    Cuentas.Sesion registrar(@RequestBody NuevaCuenta entrada) {
        return cuentas.registrar(entrada.rut(), entrada.nombre(), entrada.correo(), entrada.clave(), entrada.credencial());
    }

    @PostMapping("/login")
    Cuentas.Sesion entrar(@RequestBody Ingreso entrada) {
        return cuentas.entrar(entrada.correo(), entrada.clave());
    }

    @GetMapping
    List<Cuentas.CuentaPublica> listar(@RequestHeader(value = "X-Reserva-Token", required = false) UUID token) {
        return cuentas.listar(token);
    }

    @PutMapping("/rol")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void asignarRol(@RequestBody CambioRolRut cambio,
                    @RequestHeader(value = "X-Reserva-Token", required = false) UUID token) {
        cuentas.asignarPorRut(token, cambio.rut(), cambio.rol());
    }
}
