package ru.posts.emulator.vk;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class CommunityMessagesApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CommunityMessagesStore store;

    @BeforeEach
    void reset() {
        store.reset();
    }

    @Test
    void communityTokenCanReadConversations() throws Exception {
        mockMvc.perform(get("/method/groups.getTokenPermissions").param("access_token", "vk-community-messages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.response.permissions[0].name").value("messages"));

        mockMvc.perform(get("/method/messages.getConversations")
                        .param("access_token", "vk-community-messages")
                        .param("extended", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.response.items").isArray())
                .andExpect(jsonPath("$.response.unread_count").value(1));
    }

    @Test
    void userTokenIsRejectedForCommunityPermissions() throws Exception {
        mockMvc.perform(get("/method/groups.getTokenPermissions").param("access_token", "vk-access-admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.error_code").value(27));
    }

    @Test
    void communityAuthorizeReturnsGroupTokenWithoutState() throws Exception {
        mockMvc.perform(get("/oauth/vk/community/authorize")
                        .param("redirect_uri", "http://localhost:3000/channels/connect/vk/callback")
                        .param("state", "oauth-state")
                        .param("group_ids", "501"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", containsString("#access_token_501=")))
                .andExpect(header().string("Location", containsString("vk-community-messages")))
                .andExpect(header().string("Location", not(containsString("state="))));
    }

    @Test
    void communityAuthorizeReturnsOnlyRequestedGroupTokens() throws Exception {
        mockMvc.perform(get("/oauth/vk/community/authorize")
                        .param("redirect_uri", "http://localhost:3000/channels/connect/vk/callback")
                        .param("group_ids", "503"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", containsString("#access_token_503=")))
                .andExpect(header().string("Location", containsString("vk-community-messages-503")))
                .andExpect(header().string("Location", not(containsString("access_token_501="))));
    }
}
