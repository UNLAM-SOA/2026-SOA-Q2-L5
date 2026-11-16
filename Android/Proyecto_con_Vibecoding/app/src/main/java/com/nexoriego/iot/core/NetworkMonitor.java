package com.nexoriego.iot.core;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Monitor reactivo de conectividad basado en ConnectivityManager.NetworkCallback (cero polling).
 */
public final class NetworkMonitor {

    private static final String TAG = "NetworkMonitor";

    private final ConnectivityManager connectivityManager;
    private final MutableLiveData<Boolean> networkAvailableLiveData = new MutableLiveData<>(true);
    private final Set<Network> validatedNetworks = Collections.synchronizedSet(new HashSet<>());
    private final AtomicBoolean registered = new AtomicBoolean(false);
    private final Runnable onNetworkRegained;

    private final ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(@NonNull Network network) {
            validatedNetworks.add(network);
            boolean wasUnavailable = Boolean.FALSE.equals(networkAvailableLiveData.getValue());
            networkAvailableLiveData.postValue(true);
            Log.d(TAG, "Red disponible: " + network);
            if (wasUnavailable && onNetworkRegained != null) {
                onNetworkRegained.run();
            }
        }

        @Override
        public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities caps) {
            boolean hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            if (hasInternet) {
                boolean added = validatedNetworks.add(network);
                networkAvailableLiveData.postValue(true);
                if (added && onNetworkRegained != null) {
                    onNetworkRegained.run();
                }
            }
        }

        @Override
        public void onLost(@NonNull Network network) {
            validatedNetworks.remove(network);
            boolean anyLeft = !validatedNetworks.isEmpty() || hasActiveInternetNow();
            networkAvailableLiveData.postValue(anyLeft);
            Log.d(TAG, "Red perdida: " + network + " | disponible=" + anyLeft);
        }

        @Override
        public void onUnavailable() {
            validatedNetworks.clear();
            networkAvailableLiveData.postValue(false);
        }
    };

    public NetworkMonitor(@NonNull Context appContext, @NonNull Runnable onNetworkRegained) {
        this.connectivityManager = (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        this.onNetworkRegained = onNetworkRegained;
        networkAvailableLiveData.setValue(hasActiveInternetNow());
    }

    public void start() {
        if (connectivityManager == null || !registered.compareAndSet(false, true)) {
            return;
        }
        try {
            NetworkRequest request = new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            connectivityManager.registerNetworkCallback(request, callback);
        } catch (Exception e) {
            registered.set(false);
            Log.w(TAG, "No se pudo registrar NetworkCallback", e);
        }
    }

    public boolean isOnlineNow() {
        Boolean current = networkAvailableLiveData.getValue();
        return current != null ? current : hasActiveInternetNow();
    }

    public LiveData<Boolean> getNetworkAvailable() {
        return networkAvailableLiveData;
    }

    private boolean hasActiveInternetNow() {
        if (connectivityManager == null) return true;
        Network active = connectivityManager.getActiveNetwork();
        if (active == null) return false;
        NetworkCapabilities caps = connectivityManager.getNetworkCapabilities(active);
        return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }
}
