package com.paperagent.controller;

import com.paperagent.dto.ModelProfileUpsertRequest;
import com.paperagent.repository.AiModelProfileRepository;
import com.paperagent.service.ModelConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
class ModelSettingsControllerTest {

    @Autowired
    WebApplicationContext wac;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    ModelConfigService modelConfigService;

    @Autowired
    AiModelProfileRepository profileRepository;

    MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac).build();
        modelConfigService.resetToDefault();
    }

    @Test
    void createMultipleProfilesPersistsInDbWithoutOverwritingAndSupportsSwitchUpdateDelete() throws Exception {
        mockMvc.perform(get("/api/settings/model"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles.length()").value(0));

        // 1. Create Profile 1 (qwen4-max)
        ModelProfileUpsertRequest prof1 = new ModelProfileUpsertRequest(
                null,
                "百炼主力",
                "https://ws-demo.cn-beijing.maas.aliyuncs.com/compatible-mode/v1",
                "sk-bailian-aaaa1111bbbb2222",
                "qwen4-max",
                0.7,
                true,
                "https://ws-demo.cn-beijing.maas.aliyuncs.com/compatible-mode/v1",
                null,
                "text-embedding-v4",
                true
        );

        MvcResult res1 = mockMvc.perform(post("/api/settings/model/profiles")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(prof1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles.length()").value(1))
                .andExpect(jsonPath("$.activeProfileName").value("百炼主力"))
                .andExpect(jsonPath("$.chatModel").value("qwen4-max"))
                .andReturn();

        JsonNode json1 = objectMapper.readTree(res1.getResponse().getContentAsString());
        String id1 = json1.path("activeProfileId").asText();

        // 2. Create Profile 2 (deepseek-chat) — BOTH profiles are kept in database!
        ModelProfileUpsertRequest prof2 = new ModelProfileUpsertRequest(
                null,
                "DeepSeek 对话",
                "https://api.deepseek.com/v1",
                "sk-deepseek-cccc3333dddd4444",
                "deepseek-chat",
                0.5,
                false,
                null,
                null,
                null,
                true
        );

        MvcResult res2 = mockMvc.perform(post("/api/settings/model/profiles")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(prof2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles.length()").value(2))
                .andExpect(jsonPath("$.activeProfileName").value("DeepSeek 对话"))
                .andExpect(jsonPath("$.chatModel").value("deepseek-chat"))
                .andReturn();

        JsonNode json2 = objectMapper.readTree(res2.getResponse().getContentAsString());
        String id2 = json2.path("activeProfileId").asText();
        assertThat(id2).isNotEqualTo(id1);
        assertThat(profileRepository.count()).isEqualTo(2);

        // 3. "Save as New Profile" cloning key from Profile 1 without re-entering apiKey
        ModelProfileUpsertRequest prof3 = new ModelProfileUpsertRequest(
                id1,
                "百炼快速",
                "https://ws-demo.cn-beijing.maas.aliyuncs.com/compatible-mode/v1",
                "",
                "qwen3.8-flash",
                0.6,
                false,
                null,
                null,
                null,
                false
        );

        mockMvc.perform(post("/api/settings/model/profiles")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(prof3)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles.length()").value(3))
                .andExpect(jsonPath("$.activeProfileId").value(id2));

        // 4. Switch active model back to Profile 1
        mockMvc.perform(post("/api/settings/model/profiles/" + id1 + "/activate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeProfileId").value(id1))
                .andExpect(jsonPath("$.chatModel").value("qwen4-max"));

        assertThat(modelConfigService.resolveChatModel().getOptions().getModel()).isEqualTo("qwen4-max");

        // 5. Update Profile 2 in-place via PUT /profiles/{id} without touching Profile 1 or 3
        ModelProfileUpsertRequest update2 = new ModelProfileUpsertRequest(
                id2,
                "DeepSeek R1",
                "https://api.deepseek.com/v1",
                "",
                "deepseek-reasoner",
                0.3,
                false,
                null,
                null,
                null,
                false
        );

        mockMvc.perform(put("/api/settings/model/profiles/" + id2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(update2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles.length()").value(3))
                .andExpect(jsonPath("$.activeProfileId").value(id1));

        // 6. Delete active Profile 1 -> remaining profiles stay intact and next profile becomes active
        mockMvc.perform(delete("/api/settings/model/profiles/" + id1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles.length()").value(2))
                .andExpect(jsonPath("$.activeProfileId").value(id2))
                .andExpect(jsonPath("$.chatModel").value("deepseek-reasoner"));
    }
}
