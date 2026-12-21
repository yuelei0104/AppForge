# 隔离页面检查浏览器

第 9 周开始，Vue 构建后的页面检查默认使用此镜像。**Docker 或镜像不可用时返回环境错误，不自动启动宿主机 Chrome。** 模板开发继续暂停，能运行镜像不等于第 8 周全部 P0 已通过。

## 准备

在仓库根目录构建；镜像构建可以访问软件源，任务执行不能访问网络：

```powershell
docker build -f docker/page-check/Dockerfile -t appforge-page-check:1 .
docker image inspect --format '{{.Id}}' appforge-page-check:1
```

Windows 使用 Docker Desktop Linux 引擎。后端需要 Docker CLI、引擎权限，以及可被引擎只读挂载的本机临时文件；不向浏览器容器挂载 Docker Socket。后端本身在容器内时，需要先解决与 Docker daemon 的挂载路径映射，不能直接假设容器内部路径在宿主机存在。

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `APPFORGE_PAGE_CHECK_MODE` | `docker` | `host` 仅用于显式开发调试，不满足 OS 资源隔离验收 |
| `APPFORGE_PAGE_CHECK_IMAGE` | `appforge-page-check:1` | 由管理员配置；任务不自动拉取镜像，可指定预构建镜像 digest |
| `APPFORGE_PAGE_CHECK_CHROME_BINARY` | 空 | 仅 host 模式使用 |

修改 Spring 环境变量后重启后端。只使用新环境变量，不会将现有 `application-local.yml` 中明确设置的模式自动覆盖成所期望的配置，需核对实际加载值。

## 执行边界

- 整个浏览器进程树受 Docker/cgroup 约束：内存 512 MiB、内存加交换空间上限 512 MiB、1 CPU、128 个 PID。
- `--network none`：页面临时服务与 Chromium 在同一个隔离网络空间；其 loopback 不属于宿主机。继续设置页面 CSP，只有生成产物被提供给浏览器。
- 非 root 用户 `10001:10001`、只读根文件系统、移除 capabilities、禁止提权。不使用 privileged、host 网络或宿主机用户配置。
- 只读挂载一份包含生成产物的 JSON；任务密钥、数据库配置、源代码仓库及 Docker Socket 均不传入容器。
- `/tmp` 为限额 192 MiB tmpfs，shared memory 64 MiB；不共享真实浏览器用户目录。
- 每个静态路由独立启动容器。浏览器 15 秒、Docker 调用 30 秒超时；虚拟时间预算 4 秒。资源、输出限额、启动和超时错误都归 `ENVIRONMENT`，不触发源码自愈。
- 用户取消会终止当前 Docker CLI 并发送 `docker rm -f`；清理命令等待最多 3 秒。Docker daemon 无响应时不能承诺即时回收，worker 自身也有独立的超时；迟到结果在任务检查处被拒绝。
- stdout/DOM 最多 2 MiB；输入最多 16 MiB。worker 不输出生成源码、浏览器 stderr 或异常堆栈。

该模式提供基础页面加载检查，不证明业务交互全部正确。Chromium 在容器内使用 `--no-sandbox`，因此上述容器资源和网络边界必须全部保留；不要复制浏览器参数在宿主机执行来替代隔离模式。

## 验证

不调用真实模型的 worker HTTP/参数契约测试，在仓库根目录运行：

```powershell
python -m unittest discover -s docker/page-check -p test_worker.py -v
```

真实容器页面检查，在已有 JDK 21、依赖和 Docker 的环境运行：

```powershell
$env:APPFORGE_PAGE_CHECK_DOCKER_TEST = 'true'
cd appforge-backend
.\mvnw.cmd '-Dtest=DockerPageCheckTest' test
```

真实 Vue 构建产物检查，还需在根目录预建现有 Vue 构建镜像：

```powershell
docker build -t appforge-vue-builder:20.19.0 docker/vue-builder
$env:APPFORGE_DOCKER_TEST = 'true'
$env:APPFORGE_PAGE_CHECK_TEST = '1'
cd appforge-backend
.\mvnw.cmd '-Dtest=VueProjectRuntimeTest,DockerPageCheckTest' test
```

`DockerPageCheckTest` 的真实用例验证入口、实际 `/about` hash 路由异常和宿主机 loopback canary；未启用时明确跳过，不能记为真实通过。命令参数单测也不能替代真实容器的 OOM、CPU、PID 和取消专项验收。现有 GitHub Actions 已补镜像构建和该用例入口，执行结果以对应 workflow run 为准。

## 封面驱动

封面仍走已有 Selenium 渲染器，不与此无网络页面容器混用。仓库不再绑定开发机 ChromeDriver 路径：

- 留空 `app.cover.driver-path` / `APPFORGE_COVER_DRIVER_PATH`，且未通过 JVM 属性或 PATH 提供旧驱动时，由 Selenium Manager 自动选择匹配的驱动。
- `APPFORGE_COVER_CHROME_BINARY` 可指定浏览器；离线环境预先准备匹配的 driver，然后通过 `APPFORGE_COVER_DRIVER_PATH` 指定。
- 核对本机 `application-local.yml`、`-Dwebdriver.chrome.driver` 和 PATH，避免继续覆盖成旧版驱动。Manager 首次解析可能需要网络与缓存写权限，不能保证离线自动完成。
- `CoverChromeTest` 新增另一个 loopback 服务的 fetch、图片和顶层导航 canary，只有实际浏览器用例运行后才能更新 P0-09。

```powershell
$env:APPFORGE_COVER_CHROME_TEST = 'true'
cd appforge-backend
.\mvnw.cmd '-Dtest=CoverChromeTest' test
```

不要在聊天或测试报告中粘贴 Key。两账号和不同 Provider 的真实验收继续使用本机受保护配置，不能用受控测试替代。
