# V1.5-P3：功能默认开启与 Jev 凭据恢复

2026-12-05，Asia/Shanghai。沿用 `1.5.3`；本次无 Android 源码及安装包变更。

## 已发布行为

按项目所有者本次明确指令，已有业务功能默认开启：知识与风险依据、采购建议、应用内提醒、自然交流、多事项工作计划、单次确认、云端拍照与语音、多物品，以及开封与丢弃操作。已登录客户端重新读取服务端能力后生效；未知服务能力仍按协商结果判断，不让客户端猜测后端支持范围。

功能默认值、配置示例和发布脚本同时更新。显式 `false` 和家庭白名单继续支持回退及定向开放。采购采用现有确定性保守策略：食品与日用品、未开封、标签与保存条件已核实、24 小时内盘点，按标签日期排除不足三天的库存；策略身份进入建议依据版本。此次为功能启用授权，不声明真实媒体、模型效果或食品安全审核已完成。指定但无效的策略文件仍停止计算。

上传仍需用户同意；草稿仍需界面确认；鉴权、家庭隔离、版本重算、幂等与回执恢复保留。没有打开自动提交、调试文档、未验证注册、越权访问或后台自动上传，也没有覆盖个人已保存的通知和隐私偏好。

## Jev 为什么之前成功、服务器却不能调用

本机 `agent/jev/.cache/setup/live-smoke.json` 记录了 2026-10-24 的成功真实调用。本机凭据由 Windows 当前用户 DPAPI 加密保存，只有显式实验启动器将它注入子进程；现存正式服务器发布备份未加载该凭据，且默认关闭 Jev。这不是旧凭据已经丢失或确认失效。

本次得到用户对指定密钥和原服务器的明确授权后，使用一次性 RSA-OAEP 信封传输，只在本机内存解密，服务器保存为私密 `0600` 配置，Compose `env_file` 持续加载。仓库、回复、日志和 APK 不包含密钥。

正式运行配置现为 `JEV_MODE=assist`，四节点为 `risk_priority`、`reminder_decision`、`purchase_decision`、`knowledge_relevance`。真实调用先遇到两秒应用预算中断；按已有四秒客户端上限独立诊断得到 `MODEL_HTTP_451`。不携带密钥的同地址公开请求也得到：

> Typesafe is not available in your region.

因此，原服务器仍无法真实调用 Jev。没有尝试代理、更换地区或接口绕过限制；失败按原设计回退，不能把开关已开写成模型调用成功。[TypeSafe 官方支持入口](https://help.typesafe.ai/articles/8737694518-who-should-i-reach-out-to-with-support-requests)可用于确认该部署地区的可用性。

## 验证与运行版本

- Agent、Jev 与识别相关回归：138 通过、1 跳过。后端默认值、采购、提醒、工作计划及识别回归：25 通过、2 跳过；跳过项包含独立 PostgreSQL 并发检查，本次未另行执行。
- 百炼真实连通性：视觉和合成语音转写成功，否定语义 `Do not buy milk` 保留；不是人工真实媒体基准。
- 正式 HTTP 验证八项通过：全部产品能力、库存零模型查询、会话恢复、识别读取、家庭隔离、取消幂等、上传授权及无未确认业务写入。仅新增专用合成测试家庭和测试行；令牌已撤销，没有改动真实家庭库存。
- Jev 实际供应商调用未通过，地区 HTTP 451 证据保留；不能将整体探针的 `passed: false` 忽略为成功。
- 数据库仍为 `0017`，备份成功并在独立恢复库核对 10 张表，备份 1,076,489 字节。原数据库容器保留。
- AI / 后端镜像均为 `magicvvu/<service>:v1.5-p3-99f7700cdceb`，容器健康、后端 readiness、源码指纹和提醒/知识刷新定时器通过。
- Android、两台真机及 160 张照片/120 段录音验收本次未执行，原限制继续保留。

运行证据在 [production/deploy.json](production/deploy.json)，实际功能探针在 [validation/active-features.json](validation/active-features.json)，Jev 诊断在 [validation/jev-connectivity.json](validation/jev-connectivity.json) 与 [validation/jev-public-response.json](validation/jev-public-response.json)。

## 维护与回退

`tools/configure_jev_server.ps1` 只用于已明确授权的既有本机凭据迁移，不重建账户、不生成供应商密钥，也不覆盖已有服务端 Jev 凭据。`tools/feature_defaults_probe.py` 验证当前能力和真实 Jev；当前因地区限制返回失败是预期的事实报告。

发布通过 `tools/v15_release.py` 完成，原镜像及受限备份保留在服务器发布目录。需要回退时显式关闭相关开关，或按同一源码指纹运行该工具的 `rollback` 阶段恢复原服务配置；保留增量表和已提交回执，不用旧数据库覆盖新业务数据。
