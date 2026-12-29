package com.kmlmap.controller;

import com.kmlmap.config.KmlProperties;
import com.kmlmap.dto.KmlFileResponse;
import com.kmlmap.exception.ApiException;
import com.kmlmap.exception.GlobalExceptionHandler;
import com.kmlmap.service.KmlFileService;
import com.kmlmap.service.KmlUploadService;
import com.kmlmap.auth.AppUser;
import com.kmlmap.entity.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The HTTP layer of the file API: status codes, headers, validation and error bodies. */
class KmlFileControllerTest {

    private static final String ID = "0f8fad5b-d9cb-469f-a165-70867728950e";
    private static final long OWNER = 42;

    @TempDir
    Path tempDir;

    private KmlFileService files;
    private MockMvc mvc;

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @BeforeEach
    void setUp() {
        AppUser user = new AppUser(OWNER, "owner@example.com", "Owner", User.Role.USER, 0);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(user, null, user.authorities()));
        files = mock(KmlFileService.class);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(new KmlFileController(mock(KmlUploadService.class), files,
                mock(com.kmlmap.land.LandEditService.class)),
                        new SearchController(files))
                .setControllerAdvice(new GlobalExceptionHandler(new KmlProperties(tempDir, DataSize.ofMegabytes(50), 1000)))
                .setValidator(validator)
                .build();
    }

    private static KmlFileResponse sample(boolean visible) {
        return new KmlFileResponse(ID, "landmarks.kml", "Landmarks", 120, "ab".repeat(32),
                Instant.parse("2026-12-18T10:00:00Z"), 2, 2, 0, 0, 0, 0, null, List.of(), visible, true, 0);
    }

    @Test
    void listsFiles() throws Exception {
        when(files.list(OWNER)).thenReturn(List.of(sample(true)));
        mvc.perform(get("/api/kml-files"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$[0].id").value(ID))
                .andExpect(jsonPath("$[0].visible").value(true));
    }

    @Test
    void answers404AsJsonForUnknownFiles() throws Exception {
        when(files.get(eq(OWNER), anyString())).thenThrow(ApiException.notFound("There is no KML file with the id \"x\"."));
        mvc.perform(get("/api/kml/x"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"))
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void servesTheOriginalFileForDownload() throws Exception {
        Path stored = Files.writeString(tempDir.resolve(ID + ".kml"), "<kml/>", StandardCharsets.UTF_8);
        when(files.content(OWNER, ID)).thenReturn(new KmlFileService.StoredContent(stored, "Ünïcode name.kml", "ab".repeat(32)));
        mvc.perform(get("/api/kml-files/" + ID + "/download"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/vnd.google-earth.kml+xml"))
                .andExpect(header().string("Content-Disposition", containsString("attachment")))
                .andExpect(header().string("Content-Disposition", containsString("UTF-8''%C3%9Cn%C3%AFcode")))
                .andExpect(header().string("ETag", "\"" + "ab".repeat(32) + "\""))
                .andExpect(content().string("<kml/>"));
    }

    @Test
    void changesVisibility() throws Exception {
        when(files.setVisible(OWNER, ID, false)).thenReturn(sample(false));
        mvc.perform(patch("/api/kml/" + ID + "/visibility").contentType("application/json").content("{\"visible\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.visible").value(false));
    }

    @Test
    void refusesAVisibilityChangeWithoutAValue() throws Exception {
        mvc.perform(patch("/api/kml-files/" + ID).contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
        verify(files, never()).setVisible(anyLong(), anyString(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void deletesWithNoContent() throws Exception {
        mvc.perform(delete("/api/kml-files/" + ID)).andExpect(status().isNoContent());
        verify(files).delete(OWNER, ID);
    }

    @Test
    void validatesPageSizes() throws Exception {
        mvc.perform(get("/api/kml-files/" + ID + "/features").param("size", "5000"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value("size must be 1 to 1000"));
        verify(files, never()).features(anyLong(), anyString(), anyInt(), anyInt());
    }

    @Test
    void refusesBlankSearchText() throws Exception {
        mvc.perform(get("/api/features/search").param("q", "   "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_PARAMETER"));
        verify(files, never()).search(anyLong(), anyString(), anyInt());
    }
}
