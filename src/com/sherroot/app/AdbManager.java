package com.sherroot.app;

import android.content.Context;
import android.os.Build;

import androidx.annotation.NonNull;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;

/**
 * Concrete ADB connection manager for SherRoot's no-root cleanup mode.
 * Uses LibADB-Android (dual GPL-3.0-or-later/Apache-2.0; used here under Apache-2.0)
 * to self-pair with the headset's own Wireless Debugging service and run shell
 * commands as the Android `shell` user.
 */
public class AdbManager extends AbsAdbConnectionManager {

    private static AbsAdbConnectionManager INSTANCE;

    public static synchronized AbsAdbConnectionManager getInstance(@NonNull Context context) throws Exception {
        if (INSTANCE == null) {
            INSTANCE = new AdbManager(context);
        }
        return INSTANCE;
    }

    private final PrivateKey privateKey;
    private final Certificate certificate;

    private AdbManager(@NonNull Context context) throws Exception {
        setApi(Build.VERSION.SDK_INT);
        PrivateKey loadedKey = readPrivateKey(context);
        Certificate loadedCert = readCertificate(context);
        if (loadedKey != null && loadedCert != null) {
            privateKey = loadedKey;
            certificate = loadedCert;
        } else {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048, SecureRandom.getInstance("SHA1PRNG"));
            KeyPair keyPair = generator.generateKeyPair();
            privateKey = keyPair.getPrivate();
            certificate = generateCertificate(keyPair);
            writePrivateKey(context, privateKey);
            writeCertificate(context, certificate);
        }
    }

    private static X509Certificate generateCertificate(KeyPair keyPair) throws Exception {
        X500Name subject = new X500Name("CN=SherRoot");
        BigInteger serial = BigInteger.valueOf(System.currentTimeMillis());
        Date notBefore = new Date(System.currentTimeMillis() - 86400000L);
        Date notAfter = new Date(System.currentTimeMillis() + 3650L * 86400000L);
        JcaX509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(
                subject, serial, notBefore, notAfter, subject, keyPair.getPublic());
        ContentSigner signer = new JcaContentSignerBuilder("SHA512withRSA").build(keyPair.getPrivate());
        X509CertificateHolder holder = builder.build(signer);
        return new JcaX509CertificateConverter().getCertificate(holder);
    }

    @NonNull
    @Override
    protected PrivateKey getPrivateKey() {
        return privateKey;
    }

    @NonNull
    @Override
    protected Certificate getCertificate() {
        return certificate;
    }

    @NonNull
    @Override
    protected String getDeviceName() {
        return "SherRoot";
    }

    private static PrivateKey readPrivateKey(Context context) {
        try {
            File f = new File(context.getFilesDir(), "adb_private.der");
            if (!f.exists()) return null;
            byte[] bytes = new byte[(int) f.length()];
            try (InputStream is = new FileInputStream(f)) {
                int off = 0;
                while (off < bytes.length) {
                    int n = is.read(bytes, off, bytes.length - off);
                    if (n < 0) break;
                    off += n;
                }
            }
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(bytes));
        } catch (Exception e) {
            return null;
        }
    }

    private static Certificate readCertificate(Context context) {
        try {
            File f = new File(context.getFilesDir(), "adb_cert.der");
            if (!f.exists()) return null;
            try (InputStream is = new FileInputStream(f)) {
                return CertificateFactory.getInstance("X.509").generateCertificate(is);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static void writePrivateKey(Context context, PrivateKey key) throws Exception {
        try (OutputStream os = new FileOutputStream(new File(context.getFilesDir(), "adb_private.der"))) {
            os.write(key.getEncoded());
        }
    }

    private static void writeCertificate(Context context, Certificate cert) throws Exception {
        try (OutputStream os = new FileOutputStream(new File(context.getFilesDir(), "adb_cert.der"))) {
            os.write(cert.getEncoded());
        }
    }
}
