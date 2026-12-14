package cl.marcelapaz;

import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@Profile("reservas")
@RestController
@RequestMapping("/api/notificaciones")
class NotificacionesController {
    record AvisoVisible(String id, String titulo, String mensaje, String tipo,
                        String reservaId, java.time.Instant creadoEn, boolean leida) {}

    private final Notificaciones notificaciones;

    NotificacionesController(Notificaciones notificaciones) {
        this.notificaciones = notificaciones;
    }

    @GetMapping
    List<AvisoVisible> listar(@RequestHeader(value = "X-Reserva-Token", required = false) UUID usuario) {
        return notificaciones.listar(usuario).stream()
            .map(aviso -> new AvisoVisible(aviso.id(), aviso.titulo(), aviso.mensaje(), aviso.tipo(),
                aviso.reservaId(), aviso.creadoEn(), aviso.leida()))
            .toList();
    }

    @PutMapping("/{id}/leida")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void marcarLeida(@RequestHeader(value = "X-Reserva-Token", required = false) UUID usuario,
                     @PathVariable String id) {
        notificaciones.marcarLeida(usuario, id);
    }
}
