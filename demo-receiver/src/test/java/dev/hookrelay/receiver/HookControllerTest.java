package dev.hookrelay.receiver;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class HookControllerTest {

    private static final String BODY = "{\"id\":\"evt_1\"}";

    @Autowired
    WebApplicationContext context;

    @Autowired
    ReceiverState state;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        state.reset();
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void okAcceptsValidSignature() throws Exception {
        mvc.perform(put("/admin/secrets/ok").contentType(MediaType.TEXT_PLAIN).content("whsec_ok\n"))
                .andExpect(status().isNoContent());

        mvc.perform(signed("/hook/ok", "whsec_ok")).andExpect(status().isOk());
    }

    @Test
    void okRejectsBadSignature() throws Exception {
        mvc.perform(signed("/hook/ok", "whsec_ok")).andExpect(status().isUnauthorized());

        mvc.perform(put("/admin/secrets/ok").contentType(MediaType.TEXT_PLAIN).content("whsec_ok"))
                .andExpect(status().isNoContent());
        mvc.perform(signed("/hook/ok", "whsec_wrong")).andExpect(status().isUnauthorized());
    }

    @Test
    void flakyFailsUntilSwitchedOff() throws Exception {
        mvc.perform(put("/admin/secrets/flaky").contentType(MediaType.TEXT_PLAIN).content("whsec_flaky"))
                .andExpect(status().isNoContent());
        mvc.perform(signed("/hook/flaky", "whsec_flaky")).andExpect(status().isInternalServerError());

        mvc.perform(post("/admin/flaky").param("fail", "false")).andExpect(status().isNoContent());

        mvc.perform(signed("/hook/flaky", "whsec_flaky")).andExpect(status().isOk());
        mvc.perform(signed("/hook/flaky", "whsec_wrong")).andExpect(status().isUnauthorized());
    }

    private static MockHttpServletRequestBuilder signed(String path, String secret) {
        long timestamp = System.currentTimeMillis() / 1000;
        return post(path)
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Webhook-Id", UUID.randomUUID().toString())
                .header("X-Webhook-Timestamp", Long.toString(timestamp))
                .header("X-Webhook-Signature", "v1=" + sign(secret, timestamp))
                .content(BODY);
    }

    private static String sign(String secret, long timestamp) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256"));
            mac.update((timestamp + ".").getBytes(UTF_8));
            return HexFormat.of().formatHex(mac.doFinal(BODY.getBytes(UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
