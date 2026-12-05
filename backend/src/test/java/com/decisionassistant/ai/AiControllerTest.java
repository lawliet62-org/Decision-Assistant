package com.decisionassistant.ai;

import com.decisionassistant.common.ApiExceptionHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.UUID;

import static com.decisionassistant.ai.AiDtos.*;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AiControllerTest {

    private final StructureService service = mock(StructureService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new AiController(service))
            .setControllerAdvice(new ApiExceptionHandler()).build();

    @Test
    void structureProposalWithDeclinedAiConsentIsRejectedBeforeTheService() throws Exception {
        mvc.perform(post("/api/v1/decisions/{id}/structure-proposals", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":0,\"aiConsent\":false,\"sensitiveDataAcknowledged\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.violations", hasItem("aiConsent: AI 전송 동의가 필요합니다.")));
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"expectedVersion\":0,\"sensitiveDataAcknowledged\":true}",
            "{\"expectedVersion\":0,\"aiConsent\":null,\"sensitiveDataAcknowledged\":true}"
    })
    void structureProposalWithoutAiConsentValueIsRejectedBeforeTheService(String body) throws Exception {
        mvc.perform(post("/api/v1/decisions/{id}/structure-proposals", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void consentedStructureProposalIsCreated() throws Exception {
        var decisionId = UUID.randomUUID();
        var runId = UUID.randomUUID();
        when(service.create(eq(decisionId), any())).thenReturn(new StructureRunResponse(runId, decisionId, 2,
                StructureRun.Status.FAILED, null, "AI가 비활성화되어 있습니다.", "gemini", "fixture-model",
                StructureService.PROMPT_VERSION, StructureService.SCHEMA_VERSION, 0L, null, null, Instant.EPOCH));

        mvc.perform(post("/api/v1/decisions/{id}/structure-proposals", decisionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":2,\"aiConsent\":true,\"sensitiveDataAcknowledged\":true}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(runId.toString()))
                .andExpect(jsonPath("$.status").value("FAILED"));
        verify(service).create(decisionId, new CreateStructureProposalRequest(2, true, true));
    }

    @Test
    void capabilitiesAreDelegated() throws Exception {
        when(service.capabilities()).thenReturn(new AiCapabilitiesResponse(false, "gemini", "fixture-model", true, "고지"));

        mvc.perform(get("/api/v1/ai/capabilities"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.requiresSensitiveDataAcknowledgement").value(true))
                .andExpect(jsonPath("$.dataNotice").value("고지"));
    }
}
