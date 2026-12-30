package au.arion.alerts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import au.arion.TestDatabase;
import au.arion.alerts.AlertText.Draft;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.interfaces.ECPublicKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = TestDatabase.URL_ENV, matches = ".+")
class PushSenderTest {
    static final String ENDPOINT = "https://fcm.googleapis.com/fcm/send/abc";

    record Sent(URI endpoint, Map<String, String> headers, byte[] body) {}

    TestDatabase db;
    PushRepository store;
    long user;
    KeyPair browser;
    byte[] auth = new byte[16];
    final List<Sent> sent = new ArrayList<>();
    int status = 201;
    PushSender sender;
    Alert alert;

    @BeforeEach
    void setUp() {
        db = TestDatabase.fresh();
        store = new PushRepository(db.app);
        Long id =
                db.app.queryForObject(
                        "INSERT INTO arion.app_user(email, display_name, password_hash) VALUES ('c@example.com', 'C', 'x') RETURNING user_id",
                        Long.class);
        user = id == null ? 0 : id;
        browser = WebPush.ephemeral();
        Arrays.fill(auth, (byte) 7);
        store.subscribe(user, ENDPOINT, key(browser), WebPush.encode(auth), "Test/1.0");
        var server = WebPush.ephemeral();
        var vapid =
                WebPush.vapid(
                        key(server),
                        WebPush.encode(
                                fixed(
                                        ((java.security.interfaces.ECPrivateKey)
                                                        server.getPrivate())
                                                .getS())),
                        "https://arion.example");
        sender =
                new PushSender(
                        store,
                        JsonMapper.builder().build(),
                        vapid,
                        (endpoint, headers, body) -> {
                            sent.add(new Sent(endpoint, headers, body));
                            return status;
                        });
        alert =
                new AlertRepository(db.app)
                        .insert(
                                List.of(
                                        new Draft(
                                                user,
                                                "entry",
                                                null,
                                                null,
                                                "Quiet Thunder",
                                                "Entered.",
                                                "k1")))
                        .get(0);
    }

    static String key(KeyPair k) {
        return WebPush.encode(WebPush.raw((ECPublicKey) k.getPublic()));
    }

    static byte[] fixed(java.math.BigInteger v) {
        byte[] b = v.toByteArray();
        byte[] out = new byte[32];
        int len = Math.min(32, b.length);
        System.arraycopy(b, b.length - len, out, 32 - len, len);
        return out;
    }

    @Test
    void subscriptionsAreValidated() {
        String k = key(browser);
        String a = WebPush.encode(auth);
        assertThatThrownBy(() -> store.subscribe(user, "https://10.0.0.1/push", k, a, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.subscribe(user, ENDPOINT, "AAAA", a, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.subscribe(user, ENDPOINT, k, "AAAA", null))
                .isInstanceOf(IllegalArgumentException.class);
        // Re-subscribing the same browser updates the row in place.
        store.subscribe(user, ENDPOINT, k, a, null);
        assertThat(db.count("SELECT count(*) FROM arion.push_subscription")).isEqualTo(1);
    }

    @Test
    void deliversAnEncryptedPayloadTheBrowserCanRead() throws Exception {
        sender.deliver(alert);

        assertThat(sent)
                .singleElement()
                .satisfies(
                        s -> {
                            assertThat(s.endpoint()).hasToString(ENDPOINT);
                            assertThat(s.headers().get("Authorization"))
                                    .startsWith("vapid t=")
                                    .contains(", k=");
                            assertThat(s.headers())
                                    .containsEntry("Content-Encoding", "aes128gcm")
                                    .containsKey("TTL");
                        });
        String json = new String(decrypt(sent.get(0).body()), StandardCharsets.UTF_8);
        assertThat(json).contains("\"title\":\"Quiet Thunder\"").contains("\"id\":" + alert.id());
        assertThat(db.count("SELECT count(*) FROM arion.alert WHERE pushed_at IS NOT NULL"))
                .isEqualTo(1);
        assertThat(
                        db.count(
                                "SELECT count(*) FROM arion.push_subscription WHERE last_ok_at IS NOT NULL"))
                .isEqualTo(1);
    }

    @Test
    void goneSubscriptionsAreRemovedAndFailingOnesDropped() {
        status = 410;
        sender.deliver(alert);
        assertThat(db.count("SELECT count(*) FROM arion.push_subscription")).isZero();

        store.subscribe(user, ENDPOINT, key(browser), WebPush.encode(auth), null);
        status = 503;
        for (int i = 0; i < PushRepository.MAX_FAILURES - 1; i++) sender.deliver(alert);
        assertThat(db.count("SELECT count(*) FROM arion.push_subscription")).isEqualTo(1);
        sender.deliver(alert);
        assertThat(db.count("SELECT count(*) FROM arion.push_subscription")).isZero();
    }

    /** The browser's side of RFC 8291, to prove the payload round-trips. */
    byte[] decrypt(byte[] message) throws Exception {
        var buf = ByteBuffer.wrap(message);
        byte[] salt = new byte[16];
        buf.get(salt);
        buf.getInt();
        byte[] asPublic = new byte[buf.get()];
        buf.get(asPublic);
        byte[] ciphertext = new byte[buf.remaining()];
        buf.get(ciphertext);

        var ka = KeyAgreement.getInstance("ECDH");
        ka.init(browser.getPrivate());
        ka.doPhase(WebPush.publicKey(asPublic), true);
        byte[] uaPublic = WebPush.raw((ECPublicKey) browser.getPublic());
        byte[] ikm =
                hmac(
                        hmac(auth, ka.generateSecret()),
                        concat(
                                "WebPush: info\0".getBytes(StandardCharsets.US_ASCII),
                                uaPublic,
                                asPublic,
                                new byte[] {1}));
        byte[] prk = hmac(salt, ikm);
        byte[] cek =
                Arrays.copyOf(
                        hmac(
                                prk,
                                concat(
                                        "Content-Encoding: aes128gcm\0"
                                                .getBytes(StandardCharsets.US_ASCII),
                                        new byte[] {1})),
                        16);
        byte[] nonce =
                Arrays.copyOf(
                        hmac(
                                prk,
                                concat(
                                        "Content-Encoding: nonce\0"
                                                .getBytes(StandardCharsets.US_ASCII),
                                        new byte[] {1})),
                        12);
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(
                Cipher.DECRYPT_MODE,
                new SecretKeySpec(cek, "AES"),
                new GCMParameterSpec(128, nonce));
        byte[] padded = cipher.doFinal(ciphertext);
        assertThat(padded[padded.length - 1]).isEqualTo((byte) 2);
        return Arrays.copyOf(padded, padded.length - 1);
    }

    static byte[] hmac(byte[] key, byte[] data) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    static byte[] concat(byte[]... parts) {
        var out = new java.io.ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }
}
