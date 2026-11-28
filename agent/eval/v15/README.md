# V1.5 保留集评测

数据由独立审核人给出。每行是一个 JSON 对象，包含唯一 `id`、`locale`、`profile`、`text`、预期 `status`、`reviewer` 和带时区的 `reviewed_at`。可选字段 `risk_level`、`source_ids`、`procurement_status` 用于检查结构化结果。保留集至少 120 个去重样本，涵盖中英文及 `simple`、`food`、`cleaner` 和 `pending_unknown`。评测使用合成家庭。

| 场景 | 夹具 |
| --- | --- |
| `simple` | 一件登记的牛奶，直接读数量汇总，预期零模型请求 |
| `food` | 一件已登记标签的牛奶，中文名牛奶或英文名 Milk |
| `cleaner` | 一件家用清洁剂，英文名 Household cleaner |
| `pending_unknown` | 牛奶的待购归属未知，预期建议需要补充信息 |

在 `agent` 下运行 `python -m eval.v15.run <holdout.jsonl>`，先核对格式和覆盖。追加 `--allow-live --output <新目录>` 比较三个变体，原有 DeepSeek 预算做保守计费，Jev 使用独立评测账本。输出逐条结果、P95、付费请求、保守成本与候选门槛。缺失 Jev 配置时可显式使用 `--variants baseline specialists` 完成前两组。

评测文件及证据由测试负责人维护。单元测试使用合成夹具验证请求、作用域和退化路径。Jev 节点实际质量仍需结合独立业务人工标注和逐节点成本核查。
