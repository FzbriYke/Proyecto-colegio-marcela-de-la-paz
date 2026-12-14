package cl.marcelapaz;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.server.ResponseStatusException;

@Profile("reservas")
@RestController
// Publica el calendario compartido desde el perfil reservas.
@RequestMapping("/api/reservas")
class ReservasController {
    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm");

    record NuevaReserva(UUID salaId, LocalDate fecha, LocalTime inicio, LocalTime fin,
                        String docenteNombre, String docenteRut) {
        NuevaReserva(UUID salaId, LocalDate fecha, LocalTime inicio, LocalTime fin) {
            this(salaId, fecha, inicio, fin, "", "");
        }
    }
    record Sala(UUID id, String nombre) {}
    record Reserva(UUID id, UUID salaId, String sala, String fecha, String inicio, String fin,
                   String docenteNombre, String docenteRut) {
        Reserva(UUID id, UUID salaId, String sala, String fecha, String inicio, String fin) {
            this(id, salaId, sala, fecha, inicio, fin, "", "");
        }
    }
    // Persiste el token con la reserva. La respuesta pública omite el token.
    record Registro(Reserva reserva, UUID propietario, Boolean aprobada, Boolean rechazada,
                    String motivoRechazo) {
        boolean confirmada() {
            return !Boolean.FALSE.equals(aprobada);
        }

        boolean fueRechazada() {
            return Boolean.TRUE.equals(rechazada);
        }
    }
    record ReservaVisible(UUID id, UUID salaId, String sala, String fecha, String inicio, String fin,
                          boolean propia, boolean aprobada, boolean rechazada,
                          String docenteNombre, String docenteRut, String motivoRechazo) {}
    record Rechazo(String motivo) {}

    private final ColeccionJson<Registro> archivo;
    private final RestClient salas;
    private final Roles roles;
    private final Notificaciones notificaciones;

    @Autowired
    ReservasController(@Value("${app.salas-url}") String salasUrl, Almacenes almacenes, Roles roles,
                       Notificaciones notificaciones) {
        this.roles = roles;
        this.notificaciones = notificaciones;
        archivo = almacenes.coleccion("reservas", Registro[].class);
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(4));
        salas = RestClient.builder().baseUrl(salasUrl).requestFactory(factory).build();
    }

    // Mantiene el constructor que utilizan las pruebas unitarias del backend.
    ReservasController(String salasUrl, Almacenes almacenes, Roles roles) {
        this(salasUrl, almacenes, roles, new Notificaciones(almacenes, roles, new Cuentas(almacenes, roles)));
    }

    // Muestra los bloques y marca como propios los que coinciden con la cabecera del usuario.
    @GetMapping
    synchronized List<ReservaVisible> listar(@RequestHeader(value = "X-Reserva-Token", required = false) UUID token) {
        boolean inspector = roles.consultar(token) == Roles.Rol.INSPECTOR;
        var registros = new ArrayList<>(archivo.leer());
        return registros.stream()
            .filter(registro -> registro.confirmada() || inspector || registro.propietario().equals(token))
            .map(registro -> {
            var reserva = registro.reserva();
            boolean propia = registro.propietario().equals(token);
            return new ReservaVisible(reserva.id(), reserva.salaId(), reserva.sala(), reserva.fecha(),
                reserva.inicio(), reserva.fin(), propia, registro.confirmada(),
                registro.fueRechazada(), reserva.docenteNombre(),
                inspector || propia ? reserva.docenteRut() : "", registro.motivoRechazo());
        }).toList();
    }

    // Consulta el catálogo de salas y guarda el bloque solo cuando la misma fecha está libre.
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    synchronized Reserva crear(@RequestBody NuevaReserva entrada, @RequestHeader(value = "X-Reserva-Token", required = false) UUID token) {
        roles.exigir(token, Roles.Rol.DOCENTE);
        boolean[] creadaNueva = {false};
        Reserva creada = archivo.modificar(reservas -> {
            var duplicada = reservas.stream()
                .filter(registro -> registro.propietario().equals(token))
                .map(Registro::reserva)
                .filter(reserva -> mismaSolicitud(reserva, entrada))
                .findFirst();
            if (duplicada.isPresent()) return duplicada.get();
            var nueva = validar(UUID.randomUUID(), entrada, reservas);
            reservas.add(new Registro(nueva, token, false, false, null));
            creadaNueva[0] = true;
            return nueva;
        });
        if (creadaNueva[0]) {
            notificaciones.nuevaSolicitud(creada.docenteNombre(), creada.sala(), creada.fecha(),
                creada.inicio(), creada.fin(), creada.id());
        }
        return creada;
    }

    private static boolean mismaSolicitud(Reserva existente, NuevaReserva entrada) {
        if (entrada.salaId() == null || entrada.fecha() == null
            || entrada.inicio() == null || entrada.fin() == null) return false;
        return existente.salaId().equals(entrada.salaId())
            && existente.fecha().equals(entrada.fecha().toString())
            && existente.inicio().equals(entrada.inicio().format(HORA))
            && existente.fin().equals(entrada.fin().format(HORA));
    }

    @PutMapping("/{id}")
    synchronized Reserva modificar(@PathVariable UUID id, @RequestBody NuevaReserva entrada,
                                    @RequestHeader(value = "X-Reserva-Token", required = false) UUID token) {
        roles.exigir(token, Roles.Rol.INSPECTOR);
        return archivo.modificar(reservas -> {
            var anterior = buscar(id, reservas);
            if (anterior.fueRechazada()) throw new ResponseStatusException(HttpStatus.CONFLICT, "La solicitud ya fue rechazada");
            var reservaAnterior = anterior.reserva();
            var cambio = new NuevaReserva(entrada.salaId(), entrada.fecha(), entrada.inicio(), entrada.fin(),
                reservaAnterior.docenteNombre(), reservaAnterior.docenteRut());
            var nueva = validar(id, cambio, reservas);
            reservas.set(reservas.indexOf(anterior), new Registro(nueva, anterior.propietario(), anterior.confirmada(), false, null));
            return nueva;
        });
    }

    @PutMapping("/{id}/aprobar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    synchronized void aprobar(@PathVariable UUID id,
                              @RequestHeader(value = "X-Reserva-Token", required = false) UUID token) {
        roles.exigir(token, Roles.Rol.INSPECTOR);
        Registro[] aprobada = new Registro[1];
        archivo.modificar(reservas -> {
            var registro = buscar(id, reservas);
            if (registro.fueRechazada()) throw new ResponseStatusException(HttpStatus.CONFLICT, "La solicitud ya fue rechazada");
            if (registro.confirmada()) return null;
            var reserva = registro.reserva();
            var entrada = new NuevaReserva(reserva.salaId(), LocalDate.parse(reserva.fecha()),
                LocalTime.parse(reserva.inicio()), LocalTime.parse(reserva.fin()),
                reserva.docenteNombre(), reserva.docenteRut());
            validar(id, entrada, reservas);
            reservas.set(reservas.indexOf(registro), new Registro(reserva, registro.propietario(), true, false, null));
            aprobada[0] = registro;
            return null;
        });
        if (aprobada[0] != null) {
            var reserva = aprobada[0].reserva();
            notificaciones.respuestaReserva(aprobada[0].propietario(), true, reserva.sala(), reserva.fecha(),
                reserva.inicio(), reserva.fin(), reserva.id());
        }
    }

    @PutMapping("/{id}/rechazar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    synchronized void rechazar(@PathVariable UUID id, @RequestBody(required = false) Rechazo entrada,
                               @RequestHeader(value = "X-Reserva-Token", required = false) UUID token) {
        roles.exigir(token, Roles.Rol.INSPECTOR);
        String motivo = entrada == null || entrada.motivo() == null ? "" : entrada.motivo().trim();
        if (motivo.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica el motivo del rechazo");
        Registro[] rechazada = new Registro[1];
        archivo.modificar(reservas -> {
            var registro = buscar(id, reservas);
            if (registro.confirmada()) throw new ResponseStatusException(HttpStatus.CONFLICT, "La reserva ya está aprobada");
            if (!registro.fueRechazada()) {
                reservas.set(reservas.indexOf(registro), new Registro(registro.reserva(), registro.propietario(), false, true, motivo));
                rechazada[0] = registro;
            }
            return null;
        });
        if (rechazada[0] != null) {
            var reserva = rechazada[0].reserva();
            notificaciones.respuestaReserva(rechazada[0].propietario(), false, reserva.sala(), reserva.fecha(),
                reserva.inicio(), reserva.fin(), reserva.id(), motivo);
        }
    }

    // Conserva la firma usada por las pruebas y llamadas internas antiguas.
    synchronized void rechazar(UUID id, UUID token) {
        rechazar(id, new Rechazo("Rechazo sin motivo especificado"), token);
    }

    private Registro buscar(UUID id, List<Registro> reservas) {
        return reservas.stream().filter(r -> r.reserva().id().equals(id)).findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "La solicitud no existe"));
    }

    private Reserva validar(UUID id, NuevaReserva entrada, List<Registro> reservas) {
        if (entrada.salaId() == null || entrada.fecha() == null || entrada.inicio() == null
            || entrada.fin() == null || !entrada.inicio().isBefore(entrada.fin())
            || !entrada.inicio().equals(entrada.inicio().withSecond(0).withNano(0))
            || !entrada.fin().equals(entrada.fin().withSecond(0).withNano(0))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ingresa fecha y un horario válido");
        }
        Sala sala;
        try {
            sala = salas.get().uri("/api/salas/{id}", entrada.salaId()).retrieve().body(Sala.class);
        } catch (HttpClientErrorException.NotFound e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "La sala no existe");
        } catch (RestClientException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "El servicio de salas no está disponible");
        }
        if (sala == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "El servicio de salas devolvió una respuesta vacía");
        }
        if (reservas.stream().filter(Registro::confirmada).map(Registro::reserva)
            .anyMatch(reserva -> !reserva.id().equals(id) && cruza(entrada, reserva))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La sala ya está reservada en ese bloque");
        }
        return new Reserva(id, sala.id(), sala.nombre(),
            entrada.fecha().toString(), entrada.inicio().format(HORA), entrada.fin().format(HORA),
            entrada.docenteNombre(), entrada.docenteRut());
    }

    // Exige la credencial asociada a la reserva para cancelar.
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    synchronized void cancelar(@PathVariable UUID id, @RequestHeader(value = "X-Reserva-Token", required = false) UUID token) {
        var rol = roles.consultar(token);
        if (rol != Roles.Rol.INSPECTOR && rol != Roles.Rol.DOCENTE) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Tu cuenta no puede cancelar reservas");
        }
        archivo.modificar(reservas -> {
            boolean eliminada = reservas.removeIf(registro ->
                registro.reserva().id().equals(id) && (rol == Roles.Rol.INSPECTOR || registro.propietario().equals(token)));
            if (!eliminada) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No hay una reserva disponible para cancelar");
            }
            return null;
        });
    }

    // Solo compara bloques de la misma sala y fecha. Permite que dos bloques sean contiguos.
    static boolean cruza(NuevaReserva nueva, Reserva existente) {
        return nueva.salaId().equals(existente.salaId())
            && nueva.fecha().toString().equals(existente.fecha())
            && nueva.inicio().isBefore(LocalTime.parse(existente.fin()))
            && nueva.fin().isAfter(LocalTime.parse(existente.inicio()));
    }
}





