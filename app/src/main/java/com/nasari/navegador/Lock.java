package com.nasari.navegador;

import android.app.Activity;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;

/** Candado con huella (o PIN del teléfono) para descargas y reproductor. */
public final class Lock {

    private static long unlockedAt = 0;
    private static final long GRACE_MS = 5 * 60 * 1000;

    public interface Result {
        void ok();
    }

    public static boolean enabled(Activity a) {
        return Prefs.bool(a, Prefs.LOCK, false);
    }

    /** Pide la huella si el candado está activo; si falla o se cancela, cierra la pantalla. */
    public static void require(final Activity a, final Result onOk) {
        if (!enabled(a) || System.currentTimeMillis() - unlockedAt < GRACE_MS) {
            onOk.ok();
            return;
        }
        authenticate(a, "Descargas protegidas", "Usa tu huella o el PIN del teléfono", () -> {
            unlockedAt = System.currentTimeMillis();
            onOk.ok();
        }, a::finish);
    }

    @SuppressWarnings("deprecation")
    public static void authenticate(Activity a, String title, String subtitle, Result onOk, Runnable onFail) {
        try {
            BiometricPrompt.Builder b = new BiometricPrompt.Builder(a).setTitle(title).setSubtitle(subtitle);
            if (Build.VERSION.SDK_INT >= 30) {
                b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK
                        | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
            } else {
                b.setDeviceCredentialAllowed(true);
            }
            b.build().authenticate(new CancellationSignal(), a.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                @Override
                public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                    onOk.ok();
                }

                @Override
                public void onAuthenticationError(int errorCode, CharSequence errString) {
                    onFail.run();
                }
            });
        } catch (Exception e) {
            // Sin huella ni PIN configurados: no bloquear al usuario fuera de su propia app.
            onOk.ok();
        }
    }
}
