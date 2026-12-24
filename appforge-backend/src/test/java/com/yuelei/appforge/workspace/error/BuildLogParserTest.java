package com.yuelei.appforge.workspace.error;

import static org.junit.jupiter.api.Assertions.*;

import com.yuelei.appforge.workspace.vue.ProjectTask;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

class BuildLogParserTest {
    private static final String IMAGE = "appforge-vue-builder:20.19.0";

    @Test
    void vueSyntaxErrorExtractsFileLineColumnAndCurrentWorkspaceSnippet() {
        try (var task = task()) {
            GenerationFailure failure = BuildLogParser.parse(log("vue-syntax.txt"), task, IMAGE);
            assertEquals("SOURCE", failure.category());
            assertEquals("SOURCE_SYNTAX_ERROR", failure.code());
            assertEquals("BUILD", failure.stage());
            assertEquals("src/pages/HomePage.vue", failure.file());
            assertEquals(16, failure.line());
            assertEquals(15, failure.column());
            assertTrue(failure.snippet().contains("const broken = ;"));
            assertFalse(failure.retryable());
            assertFalse(failure.suggestion().isBlank());
        }
    }

    @Test
    void relativeImportIsSourceErrorAndSnippetIsResolvedInFailedWorkspace() {
        try (var task = task()) {
            GenerationFailure failure =
                    BuildLogParser.parse(log("relative-import.txt"), task, IMAGE);
            assertEquals("SOURCE", failure.category());
            assertEquals("SOURCE_IMPORT_NOT_FOUND", failure.code());
            assertEquals("src/router/index.js", failure.file());
            assertEquals(3, failure.line());
            assertNull(failure.column());
            assertTrue(failure.snippet().contains("./pages/HomePage.vue"));
            assertTrue(failure.message().contains("./pages/HomePage.vue"));
            assertFalse(failure.suggestion().contains("安装"));
        }
    }

    @Test
    void barePackageImportIsDependencyErrorWithoutSuggestingArbitraryInstall() {
        try (var task = task()) {
            GenerationFailure failure =
                    BuildLogParser.parse(log("dependency-import.txt"), task, IMAGE);
            assertEquals("DEPENDENCY", failure.category());
            assertEquals("DEPENDENCY_MISSING", failure.code());
            assertEquals("src/main.js", failure.file());
            assertEquals(1, failure.line());
            assertTrue(failure.snippet().contains("lodash/debounce"));
            assertTrue(failure.message().contains("lodash/debounce"));
            assertFalse(failure.suggestion().contains("npm install"));
            assertFalse(failure.suggestion().contains("安装包"));
        }
    }

    @Test
    void dockerUnavailableAndMissingImageHaveEnvironmentCodes() {
        try (var task = task()) {
            GenerationFailure unavailable =
                    BuildLogParser.parse(
                            "Cannot connect to the Docker daemon at unix:///var/run/docker.sock. "
                                    + "Is the docker daemon running?",
                            task,
                            IMAGE);
            assertEquals("ENVIRONMENT", unavailable.category());
            assertEquals("ENV_DOCKER_UNAVAILABLE", unavailable.code());
            assertTrue(unavailable.retryable());

            GenerationFailure missing =
                    BuildLogParser.parse(
                            "Unable to find image 'appforge-vue-builder:20.19.0' locally\n"
                                    + "docker: Error response from daemon: pull access denied",
                            task,
                            IMAGE);
            assertEquals("ENVIRONMENT", missing.category());
            assertEquals("ENV_IMAGE_MISSING", missing.code());
            assertTrue(missing.message().contains(IMAGE));
            assertFalse(missing.retryable());
        }
    }

    @Test
    void unknownBuildFailureIsExplicitlyDegraded() {
        try (var task = task()) {
            GenerationFailure failure = BuildLogParser.parse("build exploded\n", task, IMAGE);
            assertEquals("UNKNOWN", failure.category());
            assertEquals("BUILD_UNKNOWN", failure.code());
            assertEquals("BUILD", failure.stage());
            assertEquals("暂未识别的构建错误", failure.message());
            assertNull(failure.file());
            assertNull(failure.snippet());
            assertFalse(failure.suggestion().isBlank());
        }
    }

    @Test
    void invalidPathsAndOutOfRangeLinesNeverProduceSourceLocation() {
        try (var task = task()) {
            GenerationFailure outside =
                    BuildLogParser.parse(
                            "SyntaxError: Unexpected token\nfile: /project/../outside.js:1:1\n",
                            task,
                            IMAGE);
            assertNull(outside.file());
            assertNull(outside.line());
            assertNull(outside.snippet());

            GenerationFailure outOfRange =
                    BuildLogParser.parse(
                            "SyntaxError: Unexpected token\nfile: /project/src/main.js:999:2\n",
                            task,
                            IMAGE);
            assertEquals("src/main.js", outOfRange.file());
            assertNull(outOfRange.line());
            assertNull(outOfRange.snippet());
        }
    }

    private static ProjectTask task() {
        Map<String, String> files = new LinkedHashMap<>();
        files.put(
                "src/main.js",
                "import debounce from 'lodash/debounce'\n"
                        + "import { createApp } from 'vue'\n"
                        + "import App from './App.vue'\n");
        files.put(
                "src/router/index.js",
                "import { createRouter, createWebHashHistory } from 'vue-router'\n"
                        + "import Home from '@/pages/HomePage.vue'\n"
                        + "import HomeMissing from './pages/HomePage.vue'\n"
                        + "export default createRouter({ history: createWebHashHistory(), routes: [] })\n");
        files.put(
                "src/pages/HomePage.vue",
                "x\n".repeat(15) + "const broken = ;\n" + "<template><div /></template>\n");
        return new ProjectTask(files, event -> {});
    }

    private static String log(String name) {
        try (var stream = BuildLogParserTest.class.getResourceAsStream("/generation-errors/" + name)) {
            assertNotNull(stream, name);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException error) {
            throw new AssertionError(error);
        }
    }
}
