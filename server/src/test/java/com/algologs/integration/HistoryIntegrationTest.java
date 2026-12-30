package com.algologs.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.algologs.auth.SessionService;
import com.algologs.auth.User;
import com.algologs.auth.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** A signed-in user's analyses: saved to their history, private to them, public by link. */
@IntegrationTest
@AutoConfigureMockMvc
class HistoryIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    UserRepository users;

    @Autowired
    SessionService sessions;

    @Autowired
    JdbcTemplate jdbc;

    private String newToken() {
        return sessions.start(users.save(new User("h" + UUID.randomUUID() + "@example.com"))).accessToken();
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, String token) throws Exception {
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private String submit(String code, String token) throws Exception {
        MockHttpServletResponse response = send(post("/api/analyses")
                .header("X-Forwarded-For", UUID.randomUUID().toString().substring(0, 13))
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(java.util.Map.of("code", code))), token);
        assertThat(response.getStatus()).isEqualTo(202);
        return mapper.readTree(response.getContentAsString()).get("publicId").asText();
    }

    private JsonNode history(String token) throws Exception {
        return mapper.readTree(send(get("/api/me/analyses"), token).getContentAsString());
    }

    private static String code() {
        return "public class C {\n    // " + UUID.randomUUID() + "\n    public static void solve(int[] a) { }\n}";
    }

    @Test
    void historyBelongsToItsOwner() throws Exception {
        String mine = newToken();
        String theirs = newToken();
        String id = submit(code(), mine);

        assertThat(history(mine).at("/content/0/publicId").asText()).isEqualTo(id);
        assertThat(history(mine).at("/page/totalElements").asInt()).isEqualTo(1);
        assertThat(history(theirs).get("content")).isEmpty();
        assertThat(send(delete("/api/me/analyses/" + id), theirs).getStatus()).isEqualTo(404);
        assertThat(send(get("/api/me/analyses"), null).getStatus()).isEqualTo(401);

        // Still queued: not deletable yet.
        assertThat(send(delete("/api/me/analyses/" + id), mine).getStatus()).isEqualTo(409);
        jdbc.update("update analysis set status = 'DONE' where public_id = ?", UUID.fromString(id));
        assertThat(send(delete("/api/me/analyses/" + id), mine).getStatus()).isEqualTo(204);
        assertThat(history(mine).get("content")).isEmpty();
    }

    @Test
    void cachedResultsAreNotSharedBetweenOwners() throws Exception {
        String code = code();
        String anonymous = submit(code, null);
        jdbc.update("update analysis set status = 'DONE' where public_id = ?", UUID.fromString(anonymous));

        String token = newToken();
        assertThat(submit(code, token)).isNotEqualTo(anonymous);
        assertThat(history(token).get("content")).hasSize(1);
    }

    @Test
    void sharedResultRevealsNothingAboutItsOwner() throws Exception {
        String id = submit(code(), newToken());

        MockHttpServletResponse shared = send(get("/api/analyses/" + id), null);

        assertThat(shared.getStatus()).isEqualTo(200);
        assertThat(shared.getContentAsString()).doesNotContain("userId", "clientId", "clientIp", "jobId", "\"id\"");
    }
}
