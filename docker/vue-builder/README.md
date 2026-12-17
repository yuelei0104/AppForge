# AppForge Vue 构建镜像

这个镜像预装生成工程所需的固定依赖，运行时不执行 `npm install`，因此构建容器可以全程使用 `--network none`。

## 构建

在仓库根目录执行：

```powershell
docker build -t appforge-vue-builder:20.19.0 docker/vue-builder
```

后端默认使用 `appforge-vue-builder:20.19.0`，也可以通过环境变量 `APPFORGE_VUE_BUILD_IMAGE` 或 `appforge.vue-build.image` 覆盖。

## 维护

- 依赖版本必须与 `VueProjectFiles.PACKAGE` 中的生成工程模板保持一致。
- 修改依赖后，在 `docker/vue-builder` 中重新生成 `package-lock.json`，再重建镜像。
- CI 会在运行真实 Docker 验证前构建这个镜像。
