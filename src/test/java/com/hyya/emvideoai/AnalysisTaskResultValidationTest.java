package com.hyya.emvideoai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.dto.AnalysisTaskDetailDTO;
import com.hyya.emvideoai.domain.dto.VideoSummary;
import com.hyya.emvideoai.domain.pojo.User;
import com.hyya.emvideoai.enums.AnalysisTaskStatus;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskStageMapper;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.security.LoginUser;
import com.hyya.emvideoai.service.impl.AnalysisTaskServiceImpl;
import com.hyya.emvideoai.support.AnalysisTaskOutboxService;
import com.hyya.emvideoai.support.TranscriptArtifactReader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AnalysisTaskResultValidationTest {

    private static final Long USER_ID = 1L;
    private static final Long TASK_ID = 2L;

    @Mock
    private MediaMapper mediaMapper;

    @Mock
    private AnalysisTaskMapper taskMapper;

    @Mock
    private TranscriptArtifactReader transcriptArtifactReader;

    @Mock
    private SiliconFlowProperties siliconFlowProperties;

    @Mock
    private AnalysisTaskStageMapper stageMapper;

    @Mock
    private AnalysisTaskOutboxService analysisTaskOutboxService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private AnalysisTaskServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new AnalysisTaskServiceImpl(
                mediaMapper,
                taskMapper,
                siliconFlowProperties,
                objectMapper,
                stageMapper,
                analysisTaskOutboxService,
                transcriptArtifactReader
        );
    }

    @BeforeEach
    void authenticateUser() {
        User user = new User();
        user.setId(USER_ID);
        LoginUser principal = new LoginUser(user);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void returnsStructuredResult() {
        stubTask(AnalysisTaskStatus.SUCCESS, """
                {"summary":"视频摘要","keywords":["缓存"],"keyPoints":["过期策略"]}
                """);

        assertEquals(new VideoSummary("视频摘要", List.of("缓存"), List.of("过期策略")),
                service.getTaskDetail(TASK_ID).getResult());
    }

    @Test
    void acceptsEmptyKeywordsAndKeyPoints() {
        stubTask(AnalysisTaskStatus.SUCCESS, """
                {"summary":"视频摘要","keywords":[],"keyPoints":[]}
                """);

        assertEquals(new VideoSummary("视频摘要", List.of(), List.of()),
                service.getTaskDetail(TASK_ID).getResult());
    }

    @Test
    void returnsNoResultForQueuedTask() {
        stubTask(AnalysisTaskStatus.QUEUED, "{");

        assertNull(service.getTaskDetail(TASK_ID).getResult());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidResults")
    void rejectsInvalidSuccessfulResult(String description, String resultJson) {
        stubTask(AnalysisTaskStatus.SUCCESS, resultJson);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.getTaskDetail(TASK_ID), description);

        assertEquals(ErrorCode.INTERNAL_SERVER_ERROR, exception.getErrorCode());
    }

    private static Stream<Arguments> invalidResults() {
        return Stream.of(
                Arguments.of("数据库值为空", null),
                Arguments.of("数据库值全为空白", "  \n"),
                Arguments.of("空 JSON 对象", "{}"),
                Arguments.of("JSON null", "null"),
                Arguments.of("缺少摘要", "{\"keywords\":[],\"keyPoints\":[]}"),
                Arguments.of("缺少关键词", "{\"summary\":\"摘要\",\"keyPoints\":[]}"),
                Arguments.of("缺少知识点", "{\"summary\":\"摘要\",\"keywords\":[]}"),
                Arguments.of("摘要为 null", "{\"summary\":null,\"keywords\":[],\"keyPoints\":[]}"),
                Arguments.of("关键词为 null", "{\"summary\":\"摘要\",\"keywords\":null,\"keyPoints\":[]}"),
                Arguments.of("知识点为 null", "{\"summary\":\"摘要\",\"keywords\":[],\"keyPoints\":null}"),
                Arguments.of("摘要全为空白", "{\"summary\":\"  \",\"keywords\":[],\"keyPoints\":[]}"),
                Arguments.of("关键词含空白元素", "{\"summary\":\"摘要\",\"keywords\":[\" \"],\"keyPoints\":[]}"),
                Arguments.of("关键词含 null", "{\"summary\":\"摘要\",\"keywords\":[null],\"keyPoints\":[]}"),
                Arguments.of("知识点含空白元素", "{\"summary\":\"摘要\",\"keywords\":[],\"keyPoints\":[\" \"]}"),
                Arguments.of("知识点含 null", "{\"summary\":\"摘要\",\"keywords\":[],\"keyPoints\":[null]}"),
                Arguments.of("JSON 格式错误", "{\"summary\":"),
                Arguments.of("JSON 对象后有多余值", "{\"summary\":\"摘要\",\"keywords\":[],\"keyPoints\":[]} true")
        );
    }


    private void stubTask(AnalysisTaskStatus status, String resultJson) {
        AnalysisTaskDetailDTO task = new AnalysisTaskDetailDTO();
        task.setId(TASK_ID);
        task.setStatus(status.getCode());
        task.setResultJson(resultJson);
        when(taskMapper.selectOwnedVisibleTask(TASK_ID, USER_ID)).thenReturn(task);
    }
}
