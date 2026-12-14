package com.example.evaluacion2

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

internal fun mostrarNotificacionLocal(context: Context, aviso: NotificacionRemota) {
    val canal = "reservas"
    val administrador = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        administrador.createNotificationChannel(
            NotificationChannel(canal, "Reservas y solicitudes", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }
    val destino = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        if (aviso.tipo == "SOLICITUD" && aviso.reservaId.isNotBlank()) {
            putExtra("abrir_reserva", true)
            putExtra("reserva_id", aviso.reservaId)
        } else {
            putExtra("abrir_notificaciones", true)
        }
    }
    val pendiente = PendingIntent.getActivity(
        context, aviso.id.hashCode(), destino,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val notificacion = NotificationCompat.Builder(context, canal)
        .setSmallIcon(R.drawable.logo_marcela_paz)
        .setContentTitle(aviso.titulo)
        .setContentText(aviso.mensaje)
        .setStyle(NotificationCompat.BigTextStyle().bigText(aviso.mensaje))
        .setContentIntent(pendiente)
        .setAutoCancel(true)
        .build()
    runCatching { NotificationManagerCompat.from(context).notify(aviso.id.hashCode(), notificacion) }
}
