package com.yuelei.appforge.controller;

import com.yuelei.appforge.ai.AiModelFactory;
import com.yuelei.appforge.ai.credential.AiCredentialService;
import com.yuelei.appforge.ai.credential.AiProvider;
import com.yuelei.appforge.common.*;
import com.yuelei.appforge.exception.*;
import com.yuelei.appforge.model.dto.ai.*;
import com.yuelei.appforge.model.entity.User;
import com.yuelei.appforge.model.vo.*;
import com.yuelei.appforge.service.UserService;
import com.yuelei.appforge.workspace.AppPolicy;

import jakarta.servlet.http.HttpServletRequest;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.*;

/** 用户 BYOK 配置接口；管理员可切换平台 Key 兜底开关。 */
@RestController
@RequestMapping("/ai/credential")
@RequiredArgsConstructor
public class AiCredentialController {
    private final AiCredentialService credentials;
    private final UserService users;

    @GetMapping
    public BaseResponse<AiCredentialStatusVO> status(HttpServletRequest request) {
        User user = users.getLoginUser(request);
        return ResultUtils.success(credentials.status(user.getId()));
    }

    @GetMapping("/providers")
    public BaseResponse<AiCredentialOverviewVO> providers(HttpServletRequest request) {
        User user = users.getLoginUser(request);
        return ResultUtils.success(credentials.overview(user.getId()));
    }

    @PutMapping
    public BaseResponse<AiCredentialStatusVO> save(
            @RequestBody AiCredentialSaveRequest body, HttpServletRequest request) {
        ThrowUtils.throwIf(body == null, ErrorCode.PARAMS_ERROR);
        User user = users.getLoginUser(request);
        return ResultUtils.success(
                credentials.save(user.getId(), provider(body.provider()), body.apiKey()));
    }

    @PostMapping("/enabled")
    public BaseResponse<AiCredentialStatusVO> enabled(
            @RequestBody AiCredentialEnabledRequest body, HttpServletRequest request) {
        ThrowUtils.throwIf(body == null, ErrorCode.PARAMS_ERROR);
        User user = users.getLoginUser(request);
        return ResultUtils.success(
                credentials.setEnabled(
                        user.getId(), provider(body.provider()), body.enabled()));
    }

    @DeleteMapping
    public BaseResponse<AiCredentialStatusVO> delete(
            @RequestParam(required = false) String provider, HttpServletRequest request) {
        User user = users.getLoginUser(request);
        return ResultUtils.success(credentials.delete(user.getId(), provider(provider)));
    }

    @PostMapping("/selected")
    public BaseResponse<AiCredentialOverviewVO> selected(
            @RequestBody AiProviderSelectRequest body, HttpServletRequest request) {
        ThrowUtils.throwIf(body == null || body.provider() == null, ErrorCode.PARAMS_ERROR);
        User user = users.getLoginUser(request);
        return ResultUtils.success(credentials.select(user.getId(), body.provider()));
    }

    @PostMapping("/test")
    public BaseResponse<AiModelFactory.TestResult> test(
            @RequestBody(required = false) AiCredentialTestRequest body,
            HttpServletRequest request) {
        User user = users.getLoginUser(request);
        return ResultUtils.success(
                credentials.test(
                        user.getId(),
                        provider(body == null ? null : body.provider()),
                        body == null ? null : body.apiKey()));
    }

    @GetMapping("/admin/settings")
    public BaseResponse<AiPlatformSettingsVO> adminSettings(HttpServletRequest request) {
        requireAdmin(request);
        return ResultUtils.success(credentials.adminSettings());
    }

    @PostMapping("/admin/platform-fallback")
    public BaseResponse<AiPlatformSettingsVO> platformFallback(
            @RequestBody AiPlatformFallbackRequest body, HttpServletRequest request) {
        requireAdmin(request);
        ThrowUtils.throwIf(body == null || body.enabled() == null, ErrorCode.PARAMS_ERROR);
        return ResultUtils.success(
                credentials.setPlatformFallbackEnabled(body.enabled()));
    }

    private User requireAdmin(HttpServletRequest request) {
        User user = users.getLoginUser(request);
        ThrowUtils.throwIf(!AppPolicy.isAdmin(user), ErrorCode.NO_AUTH_ERROR);
        return user;
    }

    private static String provider(String provider) {
        return provider == null || provider.isBlank() ? AiProvider.DEEPSEEK : provider;
    }
}
