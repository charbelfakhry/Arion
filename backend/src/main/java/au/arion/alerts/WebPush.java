package au.arion.alerts;

import java.math.BigInteger;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Web Push with the JDK alone: payload encryption (RFC 8291, {@code aes128gcm} from RFC 8188) and
 * VAPID authorisation (RFC 8292). Keys and secrets are unpadded base64url, as browsers give them.
 */
final class WebPush {
    private WebPush() {}

    static final int RECORD_SIZE = 4096;

    /** Leaves room for the record header, padding delimiter and tag within one record. */
    static final int MAX_PLAINTEXT = 3_800;

    static final ECParameterSpec P256;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();

    /**
     * Push services operated by the browser vendors. Subscriptions elsewhere are refused, so a
     * client cannot make the server send requests to arbitrary hosts.
     */
    private static final Set<String> PUSH_HOST_SUFFIXES =
            Set.of(
                    "fcm.googleapis.com",
                    "android.googleapis.com",
                    "push.services.mozilla.com",
                    "push.apple.com",
                    "notify.windows.com");

    static {
        try {
            var params = AlgorithmParameters.getInstance("EC");
            params.init(new ECGenParameterSpec("secp256r1"));
            P256 = params.getParameterSpec(ECParameterSpec.class);
        } catch (GeneralSecurityException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /** The application server's VAPID identity. */
    record Vapid(
            ECPublicKey publicKey, ECPrivateKey privateKey, String publicKeyB64, String subject) {}

    static Vapid vapid(String publicB64, String privateB64, String subject) {
        if (!subject.startsWith("mailto:") && !subject.startsWith("https://")) {
            throw new IllegalArgumentException("VAPID subject must be a mailto: or https: URL");
        }
        var pub = publicKey(decode(publicB64));
        var priv = privateKey(decode(privateB64));
        // A mismatched pair would fail at every push service; refuse it at startup instead.
        try {
            byte[] probe = "arion-vapid-check".getBytes(StandardCharsets.US_ASCII);
            var signer = Signature.getInstance("SHA256withECDSAinP1363Format");
            signer.initSign(priv);
            signer.update(probe);
            byte[] sig = signer.sign();
            var verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
            verifier.initVerify(pub);
            verifier.update(probe);
            if (!verifier.verify(sig))
                throw new IllegalArgumentException("VAPID keys do not match");
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("invalid VAPID keys", e);
        }
        return new Vapid(pub, priv, B64.encodeToString(raw(pub)), subject);
    }

    static byte[] decode(String b64url) {
        return B64D.decode(b64url.strip().replace('+', '-').replace('/', '_').replace("=", ""));
    }

    static String encode(byte[] bytes) {
        return B64.encodeToString(bytes);
    }

    /** An uncompressed P-256 point (0x04 || X || Y), checked to lie on the curve. */
    static ECPublicKey publicKey(byte[] raw) {
        if (raw.length != 65 || raw[0] != 4) {
            throw new IllegalArgumentException("not an uncompressed P-256 point");
        }
        var x = new BigInteger(1, Arrays.copyOfRange(raw, 1, 33));
        var y = new BigInteger(1, Arrays.copyOfRange(raw, 33, 65));
        BigInteger p = ((ECFieldFp) P256.getCurve().getField()).getP();
        BigInteger a = P256.getCurve().getA();
        BigInteger b = P256.getCurve().getB();
        if (x.compareTo(p) >= 0
                || y.compareTo(p) >= 0
                || !y.pow(2).mod(p).equals(x.pow(3).add(a.multiply(x)).add(b).mod(p))) {
            throw new IllegalArgumentException("point is not on P-256");
        }
        try {
            return (ECPublicKey)
                    KeyFactory.getInstance("EC")
                            .generatePublic(new ECPublicKeySpec(new ECPoint(x, y), P256));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException(e);
        }
    }

    static ECPrivateKey privateKey(byte[] d) {
        if (d.length != 32)
            throw new IllegalArgumentException("P-256 private key must be 32 bytes");
        try {
            return (ECPrivateKey)
                    KeyFactory.getInstance("EC")
                            .generatePrivate(new ECPrivateKeySpec(new BigInteger(1, d), P256));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException(e);
        }
    }

    static byte[] raw(ECPublicKey key) {
        var out = new byte[65];
        out[0] = 4;
        fixed(key.getW().getAffineX(), out, 1);
        fixed(key.getW().getAffineY(), out, 33);
        return out;
    }

    private static void fixed(BigInteger v, byte[] out, int offset) {
        byte[] b = v.toByteArray();
        int len = Math.min(b.length, 32);
        System.arraycopy(b, b.length - len, out, offset + 32 - len, len);
    }

    static KeyPair ephemeral() {
        try {
            var gen = KeyPairGenerator.getInstance("EC");
            gen.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
            return gen.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] encrypt(byte[] plaintext, byte[] uaPublic, byte[] authSecret) {
        var salt = new byte[16];
        RANDOM.nextBytes(salt);
        return encrypt(plaintext, uaPublic, authSecret, ephemeral(), salt);
    }

    /** RFC 8291 section 3.4, as one record. Deterministic given the key pair and salt. */
    static byte[] encrypt(
            byte[] plaintext, byte[] uaPublic, byte[] authSecret, KeyPair as, byte[] salt) {
        if (plaintext.length > MAX_PLAINTEXT)
            throw new IllegalArgumentException("payload too large");
        if (authSecret.length != 16)
            throw new IllegalArgumentException("auth secret must be 16 bytes");
        if (salt.length != 16) throw new IllegalArgumentException("salt must be 16 bytes");
        try {
            byte[] asPublic = raw((ECPublicKey) as.getPublic());
            var agreement = KeyAgreement.getInstance("ECDH");
            agreement.init(as.getPrivate());
            agreement.doPhase(publicKey(uaPublic), true);
            byte[] ecdh = agreement.generateSecret();

            byte[] prkKey = hmac(authSecret, ecdh);
            byte[] ikm =
                    hmac(
                            prkKey,
                            concat(ascii("WebPush: info\0"), uaPublic, asPublic, new byte[] {1}));
            byte[] prk = hmac(salt, ikm);
            byte[] cek =
                    Arrays.copyOf(
                            hmac(
                                    prk,
                                    concat(ascii("Content-Encoding: aes128gcm\0"), new byte[] {1})),
                            16);
            byte[] nonce =
                    Arrays.copyOf(
                            hmac(prk, concat(ascii("Content-Encoding: nonce\0"), new byte[] {1})),
                            12);

            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(
                    Cipher.ENCRYPT_MODE,
                    new SecretKeySpec(cek, "AES"),
                    new GCMParameterSpec(128, nonce));
            byte[] body = cipher.doFinal(concat(plaintext, new byte[] {2})); // last record

            return ByteBuffer.allocate(16 + 4 + 1 + asPublic.length + body.length)
                    .put(salt)
                    .putInt(RECORD_SIZE)
                    .put((byte) asPublic.length)
                    .put(asPublic)
                    .put(body)
                    .array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The {@code Authorization} header value for one push service origin. */
    static String authorization(Vapid vapid, String audience, Instant expires) {
        return "vapid t=" + jwt(vapid, audience, expires) + ", k=" + vapid.publicKeyB64();
    }

    static String jwt(Vapid vapid, String audience, Instant expires) {
        String header = B64.encodeToString(ascii("{\"typ\":\"JWT\",\"alg\":\"ES256\"}"));
        String claims =
                B64.encodeToString(
                        ("{\"aud\":\""
                                        + audience
                                        + "\",\"exp\":"
                                        + expires.getEpochSecond()
                                        + ",\"sub\":\""
                                        + vapid.subject().replace("\"", "")
                                        + "\"}")
                                .getBytes(StandardCharsets.UTF_8));
        String signingInput = header + "." + claims;
        try {
            var signer = Signature.getInstance("SHA256withECDSAinP1363Format");
            signer.initSign(vapid.privateKey());
            signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + B64.encodeToString(signer.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The origin of a push endpoint, the VAPID audience. */
    static String audience(URI endpoint) {
        return endpoint.getScheme()
                + "://"
                + endpoint.getHost()
                + (endpoint.getPort() == -1 ? "" : ":" + endpoint.getPort());
    }

    static boolean allowedEndpoint(String endpoint) {
        URI uri;
        try {
            uri = URI.create(endpoint);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null) return false;
        if (uri.getPort() != -1 && uri.getPort() != 443) return false;
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        for (String suffix : PUSH_HOST_SUFFIXES) {
            if (host.equals(suffix) || host.endsWith("." + suffix)) return true;
        }
        return false;
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] concat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        var out = new byte[n];
        int at = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, at, p.length);
            at += p.length;
        }
        return out;
    }
}
