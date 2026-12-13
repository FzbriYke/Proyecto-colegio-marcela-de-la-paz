package com.example.evaluacion2

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

private fun NetworkCapabilities?.conInternet(): Boolean =
    this != null &&
        hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

// Indica si el teléfono tiene una red con internet que Android ya comprobó (no basta con estar conectado al wifi).
internal fun Context.hayInternet(): Boolean {
    val administrador = getSystemService(ConnectivityManager::class.java) ?: return false
    return administrador.getNetworkCapabilities(administrador.activeNetwork).conInternet()
}

// Emite true o false cada vez que el teléfono gana o pierde internet.
internal fun observarInternet(contexto: Context): Flow<Boolean> = callbackFlow {
    val administrador = contexto.getSystemService(ConnectivityManager::class.java)
    if (administrador == null) {
        trySend(false)
        awaitClose { }
        return@callbackFlow
    }
    val aviso = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capacidades: NetworkCapabilities) {
            trySend(capacidades.conInternet())
        }

        override fun onLost(network: Network) {
            trySend(false)
        }
    }
    administrador.registerDefaultNetworkCallback(aviso)
    trySend(contexto.hayInternet())
    awaitClose { administrador.unregisterNetworkCallback(aviso) }
}.distinctUntilChanged()
