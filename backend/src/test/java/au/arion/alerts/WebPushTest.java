package au.arion.alerts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.Signature;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class WebPushTest {
    // RFC 8291 Appendix A.
    static final String AS_PRIVATE = "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw";
    static final String AS_PUBLIC =
            "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
    static final String UA_PUBLIC =
            "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
    static final String SALT = "DGv6ra1nlYgDCS1FRnbzlw";
    static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";
    static final String BODY =
            "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN";

    @Test
    void encryptsTheRfc8291Example() {
        var as =
                new KeyPair(
                        WebPush.publicKey(WebPush.decode(AS_PUBLIC)),
                        WebPush.privateKey(WebPush.decode(AS_PRIVATE)));
        byte[] body =
                WebPush.encrypt(
                        "When I grow up, I want to be a watermelon"
                                .getBytes(StandardCharsets.US_ASCII),
                        WebPush.decode(UA_PUBLIC),
                        WebPush.decode(AUTH),
                        as,
                        WebPush.decode(SALT));
        assertThat(WebPush.encode(body)).isEqualTo(BODY);
    }

    @Test
    void vapidTokensVerifyWithThePublicKey() throws Exception {
        var vapid = WebPush.vapid(AS_PUBLIC, AS_PRIVATE, "https://arion.example");
        String header =
                WebPush.authorization(
                        vapid, "https://fcm.googleapis.com", Instant.ofEpochSecond(1_900_000_000));
        assertThat(header).startsWith("vapid t=").endsWith(", k=" + AS_PUBLIC);
        String jwt = header.substring("vapid t=".length(), header.indexOf(','));
        String[] parts = jwt.split("\\.");
        assertThat(new String(WebPush.decode(parts[1]), StandardCharsets.UTF_8))
                .isEqualTo(
                        "{\"aud\":\"https://fcm.googleapis.com\",\"exp\":1900000000,"
                                + "\"sub\":\"https://arion.example\"}");
        var verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
        verifier.initVerify(vapid.publicKey());
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verifier.verify(WebPush.decode(parts[2]))).isTrue();
    }

    @Test
    void refusesMismatchedOrInvalidKeys() {
        var other =
                WebPush.encode(
                        WebPush.raw(
                                (java.security.interfaces.ECPublicKey)
                                        WebPush.ephemeral().getPublic()));
        assertThatThrownBy(() -> WebPush.vapid(other, AS_PRIVATE, "https://arion.example"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WebPush.vapid(AS_PUBLIC, AS_PRIVATE, "arion"))
                .isInstanceOf(IllegalArgumentException.class);
        byte[] offCurve = WebPush.decode(UA_PUBLIC);
        offCurve[64] ^= 1;
        assertThatThrownBy(() -> WebPush.publicKey(offCurve))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void onlyBrowserPushServicesAreAllowed() {
        assertThat(WebPush.allowedEndpoint("https://fcm.googleapis.com/fcm/send/abc")).isTrue();
        assertThat(WebPush.allowedEndpoint("https://updates.push.services.mozilla.com/wpush/v2/x"))
                .isTrue();
        assertThat(WebPush.allowedEndpoint("https://web.push.apple.com/QF")).isTrue();
        assertThat(WebPush.allowedEndpoint("http://fcm.googleapis.com/x")).isFalse();
        assertThat(WebPush.allowedEndpoint("https://evilfcm.googleapis.com.attacker.io/x"))
                .isFalse();
        assertThat(WebPush.allowedEndpoint("https://169.254.169.254/latest")).isFalse();
        assertThat(WebPush.allowedEndpoint("https://fcm.googleapis.com:8443/x")).isFalse();
        assertThat(WebPush.audience(URI.create("https://fcm.googleapis.com/fcm/send/abc")))
                .isEqualTo("https://fcm.googleapis.com");
    }

    @Test
    void randomEncryptionRoundTripsThroughTheHeader() {
        var ua = WebPush.ephemeral();
        byte[] uaPublic = WebPush.raw((java.security.interfaces.ECPublicKey) ua.getPublic());
        byte[] body =
                WebPush.encrypt("{}".getBytes(StandardCharsets.UTF_8), uaPublic, new byte[16]);
        // salt(16) + rs(4) + idlen(1) + key(65) + ciphertext(2 + delimiter + 16 tag)
        assertThat(body).hasSize(16 + 4 + 1 + 65 + 3 + 16);
        assertThat(body[20]).isEqualTo((byte) 65);
        assertThatThrownBy(
                        () ->
                                WebPush.encrypt(
                                        new byte[WebPush.MAX_PLAINTEXT + 1],
                                        uaPublic,
                                        new byte[16]))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
