# V1.5-P2：更自然、能连续办事的家庭管家

日期：2026-11-30，Asia/Shanghai。AI 与业务 API 为 `1.5.2`，Android 为 `1.5.2 / versionCode 12`。基于 V1.5-P1 实施，沿用既有会话和正式草稿确认接口。

2026-12-04 后续修复：[简洁库存回复、逐件差异保留与内部状态展示](followups/2026-12-04/README.md)。11 月 30 日证据保留，最新部署与验收在该补充目录维护。

同日继续检查：[问答展示统一修复](followups/2026-12-04-qa-review/README.md)，覆盖位置与日期误追问、采购重复、风险和预测原因码、兼容读取与草稿预览，最新运行证据以此记录为准。

## 完成内容

- 新对话策略允许日常交流、情绪、方法说明、带数字和位置的整理建议；不再仅凭确认相关词汇终止本轮理解。一般建议、用户表达及已核实业务事实分开处理，执行状态继续由后端回执决定。
- 业务说明可使用自由连接语与已核实事实引用，不强制复述全部细节。支持一次格式修复、一次针对无依据业务断言的表达重写及空结束恢复，共享现有时间与费用预算；认证、工具失败和提交未知不作模型重试。
- 多事项按原文证据拆分为工作计划。后端保存计划、步骤和推进回执，当前项缺信息或待确认时暂停，支持继续、跳过、停止、重启读取和账号家庭隔离。普通聊天保留当前任务。
- 查询可继续后续事项；库存与采购每项都要独立确认。重复推进复用原请求，结果未知先恢复；只在成功回执核实后推进下一项。
- Android 显示办理进度。所有可执行动作使用后端正式只读预览，编辑后旧预览失效；预览核对后单次点击提交，移除新能力下的第二层弹窗。旧客户端保留旧交互。
- 修复“同一句重复新增被模型只提取第一项”的遗漏：存在明确分句证据时保留每项原文，支持共享动作词，由单项执行器逐项核验。后端按原文证据位置排序，模型不能改变办理顺序。已有可信引用时，“它的位置和日期”直接读取，不重新追问物品。

仍遵循“家庭为主，允许延伸”和“用户主动对话为主”。不增加打开应用后的自动问候或后台模型请求；队列推进只由用户操作或已打开的助手界面驱动。

## 接口和数据

数据库增量迁移为 `20261130_0016`，新增 `assistant_work_plans`、`assistant_work_steps`、`assistant_work_operations`。实际库存、采购、草稿及执行事件继续使用原表。

- 会话请求增加可选 `client_capabilities`；新 Android 发送 `work_plan_v1`。
- 会话即时回复、历史、恢复与分页增加可选 `work_plan`。包含计划与家庭/会话 ID、修订、当前项、步骤状态及关联任务，未完成的推进请求可恢复。
- `GET /api/v1/agent/work-plans/{id}?household_id=...` 读取进度。
- `POST /api/v1/agent/work-plans/{id}/continue`、`POST /{id}/steps/{step_id}/skip`、`POST /{id}/stop` 使用家庭 ID、请求 ID 与预期修订，均检查当前身份和会话。
- 现有 `execution-preview` 扩展到 ADD、MOVE、CONSUME、PLAN_ADD，保留 OPEN、DISCARD，增加独立实物创建数量。预览不写入库存或清单；正式提交继续使用 `/api/v1/drafts/{id}/commit`。
- 能力字段为 `assistant_flexible_dialogue`、`assistant_work_plans`、`assistant_inline_confirmation`。由后端开关与家庭灰度控制，旧客户端不发送能力时不创建多事项队列。
- 自主循环诊断增加格式修复、表达重写与澄清次数，保留调用数、读取数与耗时。内部错误码转为适合用户阅读的说明。

## 验证与边界

| 项目 | 结果 |
|---|---|
| AI 当前专项 | 246 项通过，覆盖自然表达、格式修复、拆分不遗漏、中英文、记忆、数量及专业 Agent |
| 后端当前专项 | 45 项通过，3 项 PostgreSQL 专属场景在 SQLite 中跳过；见 [backend-tests.xml](validation/backend-tests.xml) |
| 独立 PostgreSQL | 最终镜像 14 项通过，0016 全量迁移、任务并发、逐项确认、幂等回执、采购与提醒；见 [validation/postgres.json](validation/postgres.json) |
| Android | 主包与设备测试包构建，已编译单元测试 78 项通过；新增预览失效测试已编译，未连接设备执行 |
| 同模型对照 | deepseek-flash，同一 120 个合成场景，60 中文/60 英文：P1 为 53/120，P2 为 117/120；P95 分别为 2.49 秒、2.60 秒；详见 [comparison](validation/comparison/) |
| 真实服务器验收 | 独立合成账号和家庭，通过公开业务 HTTP 接口验证逐项预览、确认、重复请求、恢复及权限；见 [production/probe.json](production/probe.json) |

120 条场景是开发验收语料，包含历史上下文、指代和多事项，不是独立人工盲标保留集。自动行为得分和响应记录用于比较路由、误拒绝与办理行为；表达的人工质量评分仍未完成，不宣称智能程度或所有自然语言均已达标。P95 是合成场景的测量，不代表真机端到端延迟。

当前对照的多事项组与读取组各为 10/10。剩余 3 条分别是历史话题的格式修复失败、英文小厨房建议的表达校验失败，以及“分两次做家务”被理解为新任务，原始回复见 [remaining-cases.json](validation/comparison/remaining-cases.json)。90 条讨论场景中固定降级从 37 次降为 0 次，但结尾带问号从 19 次增加到 32 次，后续仍需人工检查不必要的追问和回复长度。模型结果存在波动，中间候选的 118/120 不作为最终成绩。评测镜像与发布镜像虽标签不同，123 个 AI 文件已逐一验证一致，见 [source-equivalence.json](validation/comparison/source-equivalence.json)。

旧 v0.9 批次测试夹具仍把一条库存设为多件，与当前逐件模型不兼容，扩展历史运行有 43 个夹具错误及旧断言失败。未通过改写历史断言或跳过来掩盖，不报告全库测试全绿。

本次另运行旧会话测试时出现 26 个同类夹具错误；扩展适配套件为 56 通过、3 跳过、4 失败，见 [backend-expanded-tests.xml](validation/backend-expanded-tests.xml)。四项涉及旧数量查询依赖模型的两条断言、聚合查询后的旧批次引用假设，以及旧契约比较器对字典类型 `title` 的处理。均保留原结果，尚未完成历史测试清理。

灰度 HTTP 验收发现旧正式预览仅支持 OPEN/DISCARD，ADD 返回 409。已保留 [probe-initial.json](production/probe-initial.json)，补齐统一预览后重新验收。此前候选镜像、首轮及中间对照结果按实际过程留存。

## 发布和恢复

运行指纹、镜像、数据库版本、业务行数及备份恢复记录见 [production/deploy.json](production/deploy.json) 与 [production/verify.json](production/verify.json)。本地与运行 OpenAPI 位于 `production/contracts/`。

契约比较仅归一化已知 Decimal 正则渲染差异。业务接口一致；AI 框架的校验错误模型另有两个可选诊断字段 `input`、`ctx` 的版本差异，完整差异保存在 [contracts/comparison.json](production/contracts/comparison.json)。新评测入口为 `python -m eval.v15_p2.run`，历史 `eval.p2.run` 保留原有 Phase 2 用法。

发布顺序为：数据库备份并在隔离库恢复验证、0016 增量迁移、兼容后端（新增能力关闭）、AI、测试家庭开启。真实闭环验收后再调整家庭灰度；工作计划仍要求客户端能力，单次确认需要新版 Android。

最终镜像为 `magicvvu/{agent,backend}:v1.5-p2-abe9be6bcf55`，数据库为 `20261130_0016`。最终发布前备份为 747439 字节，隔离恢复核对 9 张表通过。测试家庭验收后已开放 P2 服务能力，见 [rollout.json](production/rollout.json)。三端客户端能力控制继续生效，Android 验收包见 [android.json](validation/android.json)，未执行真机及大字号验收。

三个开关分别为 `P2_DIALOGUE_ENABLED`、`P2_WORK_PLANS_ENABLED`、`P2_INLINE_CONFIRMATION_ENABLED`，家庭范围由 `P2_HOUSEHOLD_ALLOWLIST` 控制。关闭即可停止新增能力；回退服务镜像时保留加法迁移和已提交回执。私有备份只在服务器保存，仓库不包含令牌和数据库备份。

首个从 P1 升级的备份保存在服务器 `.releases/v15-p2-20261130-432e5aa45410/`，保留 P1 镜像与配置；最终候选目录保存上一 P2 候选。需退回 P1 时使用首个备份的原配置和镜像，先关闭 P2 开关，保留 0016 和回执，避免误把最终目录中的中间候选当作 P1。`tools/v15_release.py rollback` 默认仅回退该次候选的直接上一版本。

Jev 保持关闭，计算采购采纳继续依赖正式策略审核。原知识缓存与调度保留，本次没有把旧来源抓取失败记作新增成功。
