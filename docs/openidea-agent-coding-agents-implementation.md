# OpenIDEA 编程智能体管理实现

源码基线为 OpenIDEA [4a2d2164][revision]。界面布局见[设置调研](openidea-agent-settings.md)，功能入口见[功能综述](openidea-agent-implementation-overview.md)。本文依据源码和已有测试用例，未运行 OpenIDEA。

「编程智能体」管理项目宿主怎样发现、启动和维护智能体 CLI。三种来源是内置、用户自定义和 ACP Registry 安装项。Rust 统一成 `ProviderSpec` 后描述为前端 `AgentProvider`，由左栏分组和详情消费。模型及权限模式可作为新任务的默认选择，实际可用选项仍由智能体能力约束。[页面][list] · [启动规格][spec]

## 1. 发现、覆盖项与实际启动

1. `agent_providers` 取当前 Host 的智能体清单并补 Registry 更新状态。页面显示已安装、可更新、缺失和自定义等状态。远程项目的检测和进程由对应 Host 负责。
2. `provider::load` 先有内置规格，再从用户配置目录的 `agents` 读取定义和内置覆盖。驱动、可执行文件、实参数组和环境变量分开保留。可执行文件和追加参数是独立字段，清空对应字段回到该字段默认值。
3. 启动解析结合子进程环境搜寻可执行文件，处理 `~`、绝对路径、PATH 及候选安装位置。界面命令预览是显示内容，启动使用解析后的程序和参数。存在管理安装的内置 CLI 可以移除托管前缀并回到普通 PATH。
4. 新任务从 `agents.defaults` 等设置取默认值，列表显隐影响选择器。探测先拿到能力和配置选项，真正打开会话后仍按该会话返回的选项工作。

[Host 清单][ops] · [路径与展示][provider-show] · [覆盖字段保存][overrides] · [定义加载][load] · [能力探测][probe]

## 2. 添加、导入和复制

| 入口 | 数据与写入 |
| --- | --- |
| 添加自定义智能体 | 输入 ID、名称、可执行文件、实参、环境及可选图标。Host 校验 ID 和来源归属，在用户配置目录下保存定义。普通自定义环境值可由 secrets 适配器持有 |
| 导入 `acp.json` | 读取 `agent_servers`，逐项生成 ACP 类型定义并回传结果。已存在、格式不支持等失败独立返回，UI 刷新已成功条目 |
| 复制为另一个实例 | 用不同 ID 保存同一可复用驱动的配置。实例可独立设置启动环境。应用设置后刷新清单和相关缓存 |

Agent ID 用于保存任务身份和查找。不同实例可以有相同驱动和不同环境，不能以显示名称或家族名称合并。[Host 写入命令][custom-ops] · [保存和导入][custom] · [相关测试][tests]

## 3. 安装、更新和登录

- **内置 CLI 安装。** 页面让用户确认它展示的安装命令，Host 用 provider ID 与已确认命令进入安装器，以 request ID 跟踪取消并按 provider 串行化。需要 Node 等前置程序时返回专门结果给 UI。
- **CLI 更新。** 先检查并返回针对当前安装的 offer。接受后复查目标和版本条件，使用已确认的确切版本。托管前缀另有删除入口。
- **Registry 安装。** 拉取宿主平台可运行的条目，网络故障时可使用缓存。相同 ID 有并发保护，输出和进度同步到设置页和项目后台任务。安装完成后刷新智能体清单。
- **登录。** 支持登录的智能体在 PTY 跑相应流程，由独立命令查询账号状态。以 Copilot 为例，账号选择写标识，认证状态由 Host 处理。CLI 凭据不需要通过普通表单复制到前端。

[CLI 命令][cli] · [具体更新器][update] · [Registry 命令][registry] · [登录和账号][auth]

## 4. OpenAir 接入与验证

复用 [ProviderRegistry](../src/main/kotlin/com/openair/acp/ProviderRegistry.kt) 和 [ShellEnvResolver](../src/main/kotlin/com/openair/acp/ShellEnvResolver.kt) 提供的注册、覆盖及环境解析。UI 的命令预览和启动应共用解析结果。对安装维护验证确认、取消、PATH 回退及失败后的状态刷新。对导入验证同 ID、无效条目和混合成功的逐项回报。

[revision]: https://github.com/l0ng-ai/openidea/commit/4a2d2164fb300cf03887681357ce5b5ee038f727
[list]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/AgentList.tsx
[spec]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/provider.rs#L19-L62
[ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L147-L160
[provider-show]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/provider.rs#L799-L958
[overrides]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/provider.rs#L959-L1099
[load]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/provider.rs#L1424-L1543
[probe]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L1351-L1385
[custom-ops]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L499-L546
[custom]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/provider.rs#L1117-L1280
[tests]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/src/features/agents/agentRegistry.test.tsx
[cli]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L1253-L1321
[update]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-agent/src/cli_update.rs
[registry]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L546-L661
[auth]: https://github.com/l0ng-ai/openidea/blob/4a2d2164fb300cf03887681357ce5b5ee038f727/crates/ide-host/src/ops/agent.rs#L305-L497
