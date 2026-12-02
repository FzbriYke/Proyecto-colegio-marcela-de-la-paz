package com.example.evaluacion2

import java.io.IOException

// Decide si un fallo debe resolverse con los datos guardados en el teléfono:
// el servidor no responde (sin red, tiempo agotado) o responde con un error 5xx.
internal fun esServidorNoDisponible(error: Throwable): Boolean =
    if (error is ApiException) error.status >= 500 else error is IOException

// Convierte el rol guardado en el teléfono. Si no hay un valor válido, la cuenta queda sin rol.
internal fun rolGuardado(valor: String?): RolRed =
    RolRed.entries.firstOrNull { it.name == valor } ?: RolRed.SIN_ROL
