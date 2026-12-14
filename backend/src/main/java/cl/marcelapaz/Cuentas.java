package cl.marcelapaz;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.InvalidKeySpecException;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

// Guarda las cuentas en el servidor (Neon). El RUT identifica a la persona y el rol queda ligado a su cuenta.
@Component
class Cuentas {
    private static final int ITERACIONES = 120_000;

    // La clave se guarda con sal (PBKDF2). El token es la credencial interna que usan los demás servicios.
    record Cuenta(String rut, String nombre, String correo, String clave, UUID token) {}
    record Sesion(UUID token, String rut, String nombre, String correo, Roles.Rol rol) {}
    record CuentaPublica(String rut, String nombre, String correo, Roles.Rol rol) {}

    private final ColeccionJson<Cuenta> archivo;
    private final Roles roles;

    Cuentas(Almacenes almacenes, Roles roles) {
        this.roles = roles;
        archivo = almacenes.coleccion("cuentas", Cuenta[].class);
    }

    // Crea la cuenta como Docente. Si la app trae su credencial anterior, se conserva para no perder su rol.
    Sesion registrar(String rut, String nombre, String correo, String clave, UUID credencial) {
        String rutLimpio = normalizarRut(rut);
        String nombreLimpio = nombre == null ? "" : nombre.strip();
        String mail = normalizarCorreo(correo);
        if (!rutValido(rutLimpio)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "RUT inválido");
        }
        if (nombreLimpio.isEmpty() || nombreLimpio.length() > 80) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Revisa el nombre");
        }
        if (mail.length() < 5 || mail.length() > 120 || !mail.contains("@")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Revisa el correo");
        }
        if (clave == null || clave.length() < 8 || clave.length() > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La contraseña debe tener entre 8 y 72 caracteres");
        }
        UUID token = credencial == null ? UUID.randomUUID() : credencial;
        String guardada = codificarClave(clave);
        archivo.modificar(cuentas -> {
            if (cuentas.stream().anyMatch(c -> c.rut().equals(rutLimpio))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Ese RUT ya está registrado");
            }
            if (cuentas.stream().anyMatch(c -> c.correo().equals(mail))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Ese correo ya está registrado");
            }
            if (cuentas.stream().anyMatch(c -> c.token().equals(token))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Esa credencial pertenece a otra cuenta");
            }
            cuentas.add(new Cuenta(rutLimpio, nombreLimpio, mail, guardada, token));
            return null;
        });
        return sesion(new Cuenta(rutLimpio, nombreLimpio, mail, guardada, token), true);
    }

    // Verifica correo y contraseña y devuelve la credencial y el rol vigente de la cuenta.
    Sesion entrar(String correo, String clave) {
        String mail = normalizarCorreo(correo);
        var cuenta = archivo.leer().stream().filter(c -> c.correo().equals(mail)).findFirst().orElse(null);
        if (cuenta == null || clave == null || !claveCoincide(clave, cuenta.clave())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Correo o contraseña incorrectos");
        }
        return sesion(cuenta, false);
    }

    // Devuelve datos básicos de las cuentas solo al Inspector; nunca incluye hashes ni credenciales.
    List<CuentaPublica> listar(UUID inspector) {
        roles.exigir(inspector, Roles.Rol.INSPECTOR);
        return archivo.leer().stream()
            .map(cuenta -> new CuentaPublica(cuenta.rut(), cuenta.nombre(), cuenta.correo(), roles.consultar(cuenta.token())))
            .sorted(Comparator.comparing(CuentaPublica::nombre, String.CASE_INSENSITIVE_ORDER))
            .toList();
    }

    List<UUID> tokensDeInspectores() {
        return archivo.leer().stream()
            .filter(cuenta -> roles.consultar(cuenta.token()) == Roles.Rol.INSPECTOR)
            .map(Cuenta::token)
            .toList();
    }

    // El Inspector cambia el rol escribiendo el RUT de la persona, sin pegar credenciales.
    void asignarPorRut(UUID inspector, String rut, Roles.Rol rol) {
        roles.exigir(inspector, Roles.Rol.INSPECTOR);
        if (rol == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selecciona un rol");
        }
        String rutLimpio = normalizarRut(rut);
        var cuenta = archivo.leer().stream().filter(c -> c.rut().equals(rutLimpio)).findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe una cuenta con ese RUT"));
        if (Roles.CORREO_INSPECTOR_PRINCIPAL.equals(cuenta.correo()) && rol != Roles.Rol.INSPECTOR) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "El Inspector principal (" + Roles.CORREO_INSPECTOR_PRINCIPAL + ") tiene un rol permanente");
        }
        roles.asignar(inspector, cuenta.token(), rol);
    }

    private Sesion sesion(Cuenta cuenta, boolean nueva) {
        Roles.Rol rol;
        if (Roles.CORREO_INSPECTOR_PRINCIPAL.equals(cuenta.correo())) {
            roles.otorgarInspector(cuenta.token());
            rol = Roles.Rol.INSPECTOR;
        } else {
            rol = nueva ? roles.registrarDocente(cuenta.token()) : roles.consultar(cuenta.token());
        }
        return new Sesion(cuenta.token(), cuenta.rut(), cuenta.nombre(), cuenta.correo(), rol);
    }

    private static String normalizarCorreo(String correo) {
        return correo == null ? "" : correo.strip().toLowerCase();
    }

    // Deja solo dígitos y K en mayúscula, sin puntos ni guion.
    static String normalizarRut(String rut) {
        if (rut == null) return "";
        var limpio = new StringBuilder();
        for (char c : rut.toCharArray()) {
            if (Character.isDigit(c) || c == 'k' || c == 'K') limpio.append(Character.toUpperCase(c));
        }
        return limpio.toString();
    }

    // Comprueba el dígito verificador con módulo 11.
    static boolean rutValido(String limpio) {
        if (limpio == null || !limpio.matches("\\d{7,8}[0-9K]")) return false;
        int suma = 0;
        int factor = 2;
        for (int i = limpio.length() - 2; i >= 0; i--) {
            suma += (limpio.charAt(i) - '0') * factor;
            factor = factor == 7 ? 2 : factor + 1;
        }
        int resto = 11 - suma % 11;
        char esperado = resto == 11 ? '0' : resto == 10 ? 'K' : (char) ('0' + resto);
        return limpio.charAt(limpio.length() - 1) == esperado;
    }

    // Formato guardado: pbkdf2$iteraciones$sal$hash.
    static String codificarClave(String clave) {
        byte[] sal = new byte[16];
        new SecureRandom().nextBytes(sal);
        return "pbkdf2$" + ITERACIONES + "$" + Base64.getEncoder().encodeToString(sal) + "$"
            + Base64.getEncoder().encodeToString(derivar(clave, sal, ITERACIONES));
    }

    static boolean claveCoincide(String clave, String guardada) {
        String[] partes = guardada == null ? new String[0] : guardada.split("\\$");
        if (partes.length != 4 || !partes[0].equals("pbkdf2")) return false;
        try {
            byte[] esperado = Base64.getDecoder().decode(partes[3]);
            byte[] calculado = derivar(clave, Base64.getDecoder().decode(partes[2]), Integer.parseInt(partes[1]));
            return MessageDigest.isEqual(esperado, calculado);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] derivar(String clave, byte[] sal, int iteraciones) {
        try {
            var especificacion = new PBEKeySpec(clave.toCharArray(), sal, iteraciones, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(especificacion).getEncoded();
        } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
            throw new IllegalStateException(e);
        }
    }
}
