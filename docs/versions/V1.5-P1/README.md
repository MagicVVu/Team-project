# V1.5-P1 家庭管家体验优化

2026-11-28，Asia/Shanghai。根据用户要求，将本轮管家体验更新正式定义为 **V1.5-P1**。AI 与业务 API 版本为 `1.5.1`，Android 为 `1.5.1 / versionCode 11`。

## 本次更新

- 全家库存、关注事项和待购查询共用家庭快照，常见中英文表达保持零模型路径。
- 允许自然的整理与应用使用交流，保留业务事实核验、草稿确认及家庭权限。
- 复合问题按原文继续完成，修复概览提前结束与“第二份在哪里”的定位问题。
- 同一助手会话连接首页、库存、采购清单和提醒；快捷入口默认收起，去重证据卡，精简常驻技术说明。
- 以用户主动对话为主，空白提示不产生自动消息或模型请求。

详细分析和命名前的实际过程保留在 [管家体验优化记录](../V1.5/管家体验优化记录.md)。V1.5 首发与命名前补丁的发布证据不改写。

## 发布范围

原服务器仍使用 `ssh magicvvu`，部署目录 `/srv/magicvvu/magicvvu-starter/deploy`。发布前确认 AI 与后端均为 `v1.5-ecb86062384d` 且健康。三方源码指纹对比确认，当前补丁与远端仅三处预期版本差异：AI 活跃工厂、后端应用及能力接口。

本次健康接口、能力接口、OpenAPI 和镜像发布标签统一标记 V1.5-P1；AI 活跃健康接口不再继承显示旧 `V1-P7` 发布号。会话协议仍为 `inventory-autonomous-1`，数据库仍为 `20261128_0015`，无需新增迁移。

当前部署结果见 [production/deploy.json](production/deploy.json)，最终运行与源码指纹核验见 [production/verify.json](production/verify.json)。镜像采用 `magicvvu/{agent,backend}:v1.5-p1-<源码指纹>`；实际标签与私有回退目录以这两份记录为准。

| 组件 | 已部署版本 |
|---|---|
| AI | `magicvvu/agent:v1.5-p1-7920f0308606`，`V1.5-P1 / 1.5.1` |
| 业务后端 | `magicvvu/backend:v1.5-p1-7920f0308606`，`V1.5-P1 / 1.5.1` |
| 数据库 | PostgreSQL 17，`20261128_0015`；原容器保留 |
| Android | `1.5.1 / versionCode 11`，Debug 验收包构建通过 |

两个服务与数据库均健康，121 个 AI 文件、28 个后端文件的运行指纹核对通过。发布前数据库备份为 713524 字节，已在临时数据库实际恢复并核对六类业务表。私有回退目录为 `~/workspace/agent/.releases/v15-p1-20261128-7920f0308606/`，包含替换前的配置和上一版本备份。

## 验证与契约

- 本次版本更新后，AI 相关回归 135 项通过；后端相关回归 25 项通过，1 项 PostgreSQL 专用场景在 SQLite 中跳过。
- 前一轮功能专项结果及历史测试限制按原记录保留。本次没有把历史失败改为跳过或宣称全量通过。
- Android 配套包重新构建为 `1.5.1 / versionCode 11`；设备体验测试尚未执行。
- 本地与实际运行 OpenAPI、AI 源码清单集中在 [production/contracts](production/contracts/)。线上只读查询、自然表达、复合问题与权限探测见 [runtime-probes.json](production/runtime-probes.json)。

线上首轮 9 个场景中，8 个完成，普通整理对话出现一次 `AUTONOMOUS_DECISION_INVALID` 并安全停止，未产生业务写入；原始结果保存在 [runtime-probes-initial.json](production/runtime-probes-initial.json)。未修改线上逻辑，随后独立复测 9 项全部完成。两轮中六类中英文快速查询均为零模型调用，非成员访问 404、未认证访问 401。模型格式异常仍属于需要观察的质量波动，不以复测通过代替失败记录或完整质量评测。

AI 的本地与运行 OpenAPI 完全一致；后端契约仅存在本机 Decimal 字符串字段的正则渲染差异，忽略该渲染项后契约一致，比较结果见 [contract-comparison.json](production/contract-comparison.json)。

采购采纳继续依赖正式审核策略，Jev 节点仍关闭。已有提醒与知识调度、业务数据、私有配置和安全限制沿用既有运行配置。已知官方来源抓取限制按原缓存与过期降级处理。

## 发布与回退

脚本使用显式版本参数，并写入独立报告目录：

```powershell
python tools/v15_release.py audit --release V1.5-P1 --read-only-audit --report-dir docs/versions/V1.5-P1/production
python tools/v15_release.py prepare --release V1.5-P1 --report-dir docs/versions/V1.5-P1/production
python tools/v15_release.py deploy --release V1.5-P1 --report-dir docs/versions/V1.5-P1/production
python tools/v15_release.py verify --release V1.5-P1 --report-dir docs/versions/V1.5-P1/production
python tools/v15_release.py capture --release V1.5-P1 --report-dir docs/versions/V1.5-P1/production
python tools/butler_runtime_probe.py --report-dir docs/versions/V1.5-P1/production
```

发布前备份 Compose、镜像运行配置与数据库，在临时库验证恢复后再替换服务；失败自动回退。回退使用本次记录中的旧 Compose 与上一版本镜像，保留增量表和业务回执。回退前应确认没有后续部署，不使用已过时的备份覆盖新配置。

仓库仅保留脱敏发布记录、契约、代码和测试；数据库备份与环境凭据保存在服务器私有发布目录。
