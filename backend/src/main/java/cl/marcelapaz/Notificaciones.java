package cl.marcelapaz;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Component
class Notificaciones {
    record Aviso(String id, UUID destinatario, String titulo, String mensaje, String tipo,
                 String reservaId, Instant creadoEn, boolean leida) {}

    private final ColeccionJson<Aviso> avisos;
    private final Roles roles;
    private final Cuentas cuentas;

    Notificaciones(Almacenes almacenes, Roles roles, Cuentas cuentas) {
        this.avisos = almacenes.coleccion("notificaciones", Aviso[].class);
        this.roles = roles;
        this.cuentas = cuentas;
    }

    synchronized List<Aviso> listar(UUID usuario) {
        exigirCuenta(usuario);
        return avisos.leer().stream().filter(aviso -> aviso.destinatario().equals(usuario))
            .sorted(Comparator.comparing(Aviso::creadoEn).reversed()).toList();
    }

    synchronized void marcarLeida(UUID usuario, String id) {
        exigirCuenta(usuario);
        avisos.modificar(lista -> {
            int indice = -1;
            for (int i = 0; i < lista.size(); i++) {
                if (lista.get(i).id().equals(id) && lista.get(i).destinatario().equals(usuario)) {
                    indice = i;
                    break;
                }
            }
            if (indice < 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "La notificación no existe");
            Aviso aviso = lista.get(indice);
            if (!aviso.leida()) lista.set(indice, new Aviso(aviso.id(), aviso.destinatario(), aviso.titulo(),
                aviso.mensaje(), aviso.tipo(), aviso.reservaId(), aviso.creadoEn(), true));
            return null;
        });
    }

    void nuevaSolicitud(String nombreDocente, String sala, String fecha, String inicio, String fin, UUID reservaId) {
        List<UUID> inspectores = cuentas.tokensDeInspectores();
        enviar(inspectores, "Nueva solicitud de sala",
            nombreDocente + " solicitó " + sala + " para el " + fecha + " de " + inicio + " a " + fin + ".",
            "SOLICITUD", reservaId);
    }

    void respuestaReserva(UUID docente, boolean aprobada, String sala, String fecha, String inicio,
                          String fin, UUID reservaId) {
        respuestaReserva(docente, aprobada, sala, fecha, inicio, fin, reservaId, null);
    }

    void respuestaReserva(UUID docente, boolean aprobada, String sala, String fecha, String inicio,
                          String fin, UUID reservaId, String motivoRechazo) {
        enviar(List.of(docente), aprobada ? "Reserva aceptada" : "Reserva rechazada",
            "Tu solicitud para " + sala + " el " + fecha + " de " + inicio + " a " + fin
                + (aprobada ? " fue aceptada." : " fue rechazada. Motivo: " + motivoRechazo),
            aprobada ? "ACEPTADA" : "RECHAZADA", reservaId);
    }

    private synchronized void enviar(List<UUID> destinatarios, String titulo, String mensaje,
                                     String tipo, UUID reservaId) {
        if (destinatarios.isEmpty()) return;
        for (UUID destinatario : destinatarios) {
            Aviso aviso = new Aviso(UUID.randomUUID().toString(), destinatario, titulo, mensaje,
                tipo, reservaId.toString(), Instant.now(), false);
            avisos.modificar(lista -> { lista.add(aviso); return null; });
        }
    }

    private void exigirCuenta(UUID usuario) {
        if (usuario == null || roles.consultar(usuario) == Roles.Rol.SIN_ROL) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Inicia sesión para ver notificaciones");
        }
    }
}
