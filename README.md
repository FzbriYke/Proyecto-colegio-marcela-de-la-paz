# Escuela Escritora Marcela Paz — Experiencia de Aprendizaje 3

Aplicación Android para gestionar la disponibilidad de salas de una escuela. En «Reservas» se consultan las salas disponibles para un horario y se solicitan o cancelan reservas. El backend recibe una credencial aleatoria para verificar el rol y la propiedad de la reserva. Los datos personales del perfil y los documentos permanecen en el dispositivo.

La pestaña «Reservas» reúne los modos «En red» y «En este dispositivo». Cada modo verifica la disponibilidad en su propio catálogo y conserva las reservas existentes.

El catálogo local predefinido incluye 12 aulas numeradas para la app, dos salas de computación, un laboratorio de ciencias y una biblioteca. Se tomó como referencia el establecimiento de San Bernardo (RBD 10571). La capacidad de cada sala figura como pendiente de confirmación. [Proyecto Educativo Institucional, pág. 7](https://wwwfs.mineduc.cl/Archivos/infoescuelas/documentos/10571/ProyectoEducativo10571.pdf)

## Arquitectura

| Componente | Responsabilidad | Persistencia |
|---|---|---|
| Android, Kotlin y Jetpack Compose | Interfaz, cuenta local, validación y consumo HTTP | Room, archivos internos y preferencias |
| Servicio de salas, Spring Boot | Catálogo de salas con nombre único y capacidad positiva | `datos/salas.json` |
| Servicio de reservas, Spring Boot | Verificación de sala por HTTP, control de cruces y cancelación por propietario | `datos/reservas.json` |
| Servicio de notificaciones, Spring Boot | Guarda la bandeja de avisos de cada cuenta | PostgreSQL de Neon |

Cada microservicio corre en su propio proceso, con un perfil de Spring y un puerto diferente. El servicio de reservas consulta al de salas antes de guardar cada solicitud. Para la demostración académica, cada servicio usa un archivo JSON persistente con escritura atómica y una instancia por servicio. Se inicia en la interfaz de loopback. La autenticación de cuentas es local y el token de cancelación es una credencial de demostración. Esta configuración está diseñada para un emulador o entorno de pruebas controlado.

## Despliegue con Render y Neon

El despliegue ejecuta los módulos de salas y reservas en un solo servicio HTTPS de Render. Spring Boot guarda las salas, reservas y roles en PostgreSQL de Neon, en la tabla `escuela_colecciones`. El modo local de Android usa Room. El backend puede seguir ejecutándose en el equipo con los perfiles locales y sus archivos JSON.

1. En Neon, crea o selecciona una base para este proyecto. En **Connect**, identifica el host, el nombre de la base, el usuario y la contraseña. [Guía de conexión de Neon](https://neon.com/docs/connect/connect-from-any-app)
2. En Render, crea un **Blueprint** con el repositorio de este proyecto y la rama `main`. El archivo `render.yaml` apunta a `backend/Dockerfile`. Si creas un Web Service manualmente, usa **Docker**, conserva la raíz del repositorio como contexto y configura `./backend/Dockerfile`. [Guía de Blueprints de Render](https://render.com/docs/infrastructure-as-code)
3. Ingresa estas variables en Render. Los valores de la tabla son ejemplos. Coloca los datos reales en el panel de Render.

   | Variable | Valor |
   |---|---|
   | `DB_URL` | `jdbc:postgresql://HOST_DE_NEON/NOMBRE_DE_BASE?sslmode=require&channelBinding=require` |
   | `DB_USERNAME` | El usuario de la base de Neon |
   | `DB_PASSWORD` | La contraseña de ese usuario |

4. Cuando Render muestre el servicio activo, abre `/api/health` en su URL HTTPS para comprobar el arranque. Abre también `/api/salas` y `/api/reservas` para verificar la lectura en Neon. Las colecciones de una base nueva empiezan vacías.
5. En Android Studio añade `apiUrl=https://TU-SERVICIO.onrender.com` al archivo local `local.properties` y vuelve a compilar. También puedes pasar la URL a Gradle con `-PapiUrl=https://TU-SERVICIO.onrender.com`. Android se conecta a Render por HTTPS y el backend se conecta a Neon.

## Notificaciones

La campana de Inicio abre la bandeja de **Notificaciones**. El backend guarda los avisos en Neon cuando un docente envía una solicitud y cuando un inspector la acepta o rechaza. La app revisa los avisos cada 30 segundos mientras está abierta y muestra una notificación de Android al detectar una nueva. Android 13 o posterior solicita permiso la primera vez que se abre Inicio. Este modo sencillo no necesita Firebase; los avisos del sistema Android no llegan mientras la app está completamente cerrada.

## Inicio rápido en Windows

Abre la carpeta raíz en Android Studio y sincroniza Gradle para cargar los módulos `:app` y `:backend`. El proyecto usa JDK 25 para ejecutar Gradle y JDK 21 para compilar el backend con el toolchain de Gradle. La app requiere SDK 37 y un emulador con API 33 o posterior. La primera ejecución de Gradle puede necesitar internet.

Abre dos terminales en la raíz del proyecto y ejecuta un comando en cada una. Ambos servicios usarán la carpeta `datos` de la raíz.

```powershell
.\gradlew.bat :backend:bootRun --args="--spring.profiles.active=salas"
```

```powershell
.\gradlew.bat :backend:bootRun --args="--spring.profiles.active=reservas"
```

También puedes generar el JAR ejecutable con `.\gradlew.bat :backend:bootJar`. Queda en `backend/build/libs/gestion-escolar-1.0.0.jar` y acepta los mismos argumentos de perfil con `java -jar`.

Verifica el arranque:

```powershell
Invoke-RestMethod http://127.0.0.1:8081/api/salas
Invoke-RestMethod http://127.0.0.1:8082/api/reservas
```

Instala el APK firmado en el emulador. El APK apunta a `10.0.2.2`, que permite al emulador conectarse con el equipo que lo ejecuta.

```powershell
adb install Escuela-Marcela-Paz-EA3-release.apk
```

Si tienes otra versión con el mismo identificador y una firma distinta, usa un emulador limpio para preservar los datos de la instalación anterior.

## Cuentas, roles y modo sin conexión

Las cuentas se guardan en el servidor (tabla `cuentas` en Neon) con el RUT como identidad. La contraseña se almacena con sal (PBKDF2). Al registrarse, la cuenta recibe el rol **Docente**. El rol queda ligado a la cuenta, no a la instalación, así que sobrevive a reinstalar la app o cambiar de teléfono.

Los **Inspectores** cambian roles en **Cuentas** escribiendo el RUT de la persona. No existen credenciales que copiar ni pegar. El Inspector principal tiene un rol permanente y el servidor impide que un Inspector se quite su propio rol. Un docente puede solicitar una sala y cancelar sus propias solicitudes. Un inspector puede aprobar, editar o cancelar solicitudes en ambos modos de reserva. Una solicitud pendiente no bloquea la sala. Al aprobarla se verifican los cruces otra vez.

**Si el servidor no responde** (Render dormido o caído, Neon sin servicio o sin internet), la app sigue funcionando:

- El ingreso prueba primero el servidor y, si no responde, usa la cuenta guardada en el teléfono (Room). Cada ingreso exitoso en el servidor actualiza esa copia.
- El último rol conocido queda guardado en el teléfono y se vuelve a validar cuando hay conexión.
- Una cuenta creada sin conexión se sube al servidor en el siguiente ingreso con conexión. Conserva su credencial y su rol.
- Las reservas y salas del modo «En este dispositivo» no dependen del servidor.
- Las acciones del Inspector que modifican datos del servidor (aprobar, rechazar, cambiar roles) requieren conexión.

El script `backend/asignar-rol.ps1` sigue disponible para asignar roles por credencial desde el servidor.

## Contrato REST

| Método y ruta | Servicio | Resultado |
|---|---|---|
| `GET /api/salas` | 8081 | Catálogo de salas |
| `GET /api/salas/{id}` | 8081 | Datos de una sala o 404 |
| `GET /api/salas/rol` | 8081 | Devuelve el rol de la credencial enviada. |
| `PUT /api/salas/rol` | 8081 | Asigna `rol` a una `credencial`. Requiere rol inspector. |
| `POST /api/cuentas/registro` | 8081 | Crea una cuenta con `rut`, `nombre`, `correo` y `clave`. Retorna 201, 400 por datos inválidos o 409 si el RUT o el correo ya existen. |
| `POST /api/cuentas/login` | 8081 | Verifica `correo` y `clave`. Retorna la credencial interna y el rol, o 401. |
| `PUT /api/cuentas/rol` | 8081 | Asigna `rol` a la cuenta con ese `rut`. Requiere rol inspector. |
| `POST /api/salas/rol/docente` | 8081 | Da de alta una credencial nueva como Docente. Conserva los roles existentes, incluidas las revocaciones. |
| `POST /api/salas` | 8081 | Crea una sala con `nombre`, `capacidad` y `ubicacion`. Requiere rol inspector. |
| `PUT /api/salas/{id}` | 8081 | Modifica una sala existente. Requiere rol inspector. |
| `GET /api/reservas` | 8082 | Lista pública sin datos personales. La cabecera opcional `X-Reserva-Token` permite identificar reservas propias. |
| `POST /api/reservas` | 8082 | Crea con `salaId`, `fecha` en ISO, `inicio` y `fin` en `HH:mm`. Requiere `X-Reserva-Token` con rol docente. Retorna 201, 400 por datos inválidos, 404 por sala inexistente, 409 por cruce o 503 si salas no está disponible. |
| `PUT /api/reservas/{id}` | 8082 | Cambia sala, fecha u horario y conserva al propietario. Requiere rol inspector. |
| `PUT /api/reservas/{id}/aprobar` | 8082 | Confirma una solicitud pendiente si el bloque está libre. Requiere rol inspector. |
| `PUT /api/reservas/{id}/rechazar` | 8082 | Rechaza una solicitud pendiente y conserva el resultado para su propietario. Requiere rol inspector. |
| `DELETE /api/reservas/{id}` | 8082 | Inspector puede cancelar cualquier reserva. Docente puede cancelar la propia. Retorna 204 o 404. |
| `GET /api/notificaciones` | 8082 | Bandeja de avisos de la cuenta identificada por `X-Reserva-Token`. |
| `PUT /api/notificaciones/{id}/leida` | 8082 | Marca como leído un aviso propio. |

## Pruebas y compilación

```powershell
.\gradlew.bat :app:testDebugUnitTest :backend:test
```

Las pruebas Android cubren validaciones de RUT, confirmación de contraseña, horarios y el respaldo sin conexión. Las de Spring comprueban cruces, bloques contiguos, el mismo horario en otra sala o fecha y las cuentas (registro, ingreso, RUT y contraseña con sal). Render ejecuta estas pruebas al construir el servicio.

Para generar y firmar otro APK, desde Android Studio usa **Build → Generate Signed Bundle / APK → APK → release** con tu propio almacén de claves. En línea de comandos, genera y firma con las herramientas de compilación del SDK. El APK release generado por Gradle ya está alineado.

```powershell
.\gradlew.bat :app:assembleRelease --no-configuration-cache
apksigner sign --ks escuela-release.jks --out Escuela-Marcela-Paz-EA3-release.apk app\build\outputs\apk\release\app-release-unsigned.apk
apksigner verify --verbose --print-certs Escuela-Marcela-Paz-EA3-release.apk
```

El modo release desactiva la minificación porque la optimización parcial heredada provocaba un error al iniciar AndroidX en este proyecto. El APK entregado usa una firma de demostración. Guarda tu propia clave si vas a distribuir actualizaciones. Los APK con firmas distintas se tratan como instalaciones incompatibles para una actualización.

## Alcance frente al EFT

El proyecto aborda una necesidad del caso Escuela Escritora Marcela Paz. Permite registrar y consultar disponibilidad y evitar cruces de reservas de salas. La correspondencia con los parámetros específicos del EFT queda pendiente de revisión cuando se facilite esa pauta.




