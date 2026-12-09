package com.sshdaemon.sshd;

import static org.bouncycastle.jce.provider.BouncyCastleProvider.PROVIDER_NAME;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.sshd.common.util.security.SecurityProviderRegistrar;
import org.apache.sshd.common.util.security.SecurityUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.security.KeyPairGenerator;

import javax.crypto.Cipher;
import javax.crypto.Mac;

/**
 * Bulk SSH crypto must not come from pure-Java BouncyCastle: it can't use the ARMv8
 * AES/SHA instructions, so transfers become CPU-bound and real devices thermally
 * throttle. On Android (no SunJCE registrar) MINA SSHD would otherwise pick BC for
 * every Cipher/Mac. A desktop JVM picks SunJCE first anyway, so resolving a Cipher
 * here would pass regardless; instead assert directly on the BC registrar.
 */
class SshDaemonCryptoProviderTest {

    private static SecurityProviderRegistrar bc;

    @BeforeAll
    static void loadDaemon() throws Exception {
        // Runs SshDaemon's static initializer (provider registration + properties).
        Class.forName(SshDaemon.class.getName());
        // SSHD registers its provider registrars lazily on first entity lookup.
        SecurityUtils.getCipher("AES/CTR/NoPadding");
        assertTrue(SecurityUtils.isRegistrationCompleted());
        bc = SecurityUtils.getRegisteredProvider(PROVIDER_NAME);
        assertNotNull(bc, "BouncyCastle registrar should be registered");
    }

    @ParameterizedTest
    @ValueSource(strings = {"AES/CTR/NoPadding", "AES/GCM/NoPadding"})
    void bouncyCastleDeclinesCiphers(String transformation) {
        assertFalse(bc.isSecurityEntitySupported(Cipher.class, transformation));
    }

    @ParameterizedTest
    @ValueSource(strings = {"HmacSHA256", "HmacSHA512"})
    void bouncyCastleDeclinesMacs(String algorithm) {
        assertFalse(bc.isSecurityEntitySupported(Mac.class, algorithm));
    }

    @Test
    void bouncyCastleStillServesKeys() {
        assertTrue(bc.isSecurityEntitySupported(KeyPairGenerator.class, "EC"));
    }
}
