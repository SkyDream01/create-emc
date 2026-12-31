# Create: EMC 1.1.8 服务端回归记录

适用于 Minecraft 26.3。以 `1baefdde350577977e42f1640ff639bd95a83b28` 的 1.1.7 为基线，在 Windows 上使用 JDK 25.0.3、NeoForge 26.3.0.118、Create: Adapted 99.99-fix4 和 Equivox 文件 9409456 验证。

## 验证结果

在 26.3 工作区用 Gradle Wrapper 执行 `build runGameTestServer -PgameTestDir=build/qa118-gametest`。本次使用本机已缓存的依赖，另加 `--offline`。

- 构建和 `verifyModJar` 通过，包内 84 个 JSON 文件及每种语言的 250 条翻译通过检查。
- 服务端 GameTest 共 115 项，全部通过。XML 报告中没有失败、错误或跳过的用例。报告位于 `build/qa118-gametest/create-emc-gametest-report.xml`。
- `build/libs/create-emc-1.1.8+mc26.3.jar` 的压缩包完整性、模组版本、Minecraft 版本、依赖及关键类均已核对。测试类、测试配方和测试标签未打包。
- 本次产物的 SHA-256 为 `aa7b043e2722f933b4ea5f5f6e25e499bfd55f81e248634c58b78622c7dcffbc`。

## 双版本同步复测

在 Minecraft 26.3 工作区用 JDK 25 执行 `.\gradlew.bat --offline jar --rerun build clientTestClasses runGameTestServer -PgameTestDir=build/sync118-gametest`。重新打包后的 SHA-256 与上方记录相同。`build/sync118-gametest/create-emc-gametest-report.xml` 中的 115 项测试全部通过。客户端测试代码已编译，未启动图形客户端。

本次将两个分支的 VS Code 启动路径改为相对当前工作区解析，并补充规划器类文件和三条异常提示的打包检查。核对两个版本的 JAR 时，按各自的物品标识和配方格式比对了 19 个生存配方。两边的图案、原料、所需储能和产物一致。

## 本次新增的 12 项测试

| 场景 | 核对内容 |
| --- | --- |
| 真实蓝图 | 大炮缺工作台时暂停。只补一根原木后自动制造木板和工作台、恢复发射，箱主学会两种产物，原独立目标不变。 |
| 多目标回退 | 金锭、红石各一份，两个目标分别接受两种材料和仅金锭。正反顺序均成功。只有一份材料时不能重复使用。 |
| 整单 EMC | 有一枚金锭、可兑换金锭与红石时，为后续目标留下金锭，清单和实际扣费都是一份红石的价格。 |
| 单箱结算 | 两个箱子分别能制造一件时，不能拼成一笔发射订单。补齐一个箱子后只从该箱制造，预览不能拿来扣费。 |
| 工具耐久 | 两次损耗共用一把新剪刀。清单与发射均只算一次兑换，退回的剪刀损耗两点耐久。 |
| 外部库存 | 木桶被同物品、同数量的新木桶替换后，旧计划不得扣料。重新规划后能完成供料。 |
| 标签与需求合并 | 三个槽位的候选材料交叠，按容量分配 40 批。300 个重复需求合并后可使用 153 份金锭和 147 份红石。 |
| 混合批次 | 513 块橡木板加 511 块白桦木板正好制造 256 张工作台。无额外兑换或剩余。 |
| 递归边界 | 区分封闭循环、深度触限和缺少基础物品。已有成品可供料，不能抵扣新增订单。补入真实中间件后可重试。 |
| 知识变更 | 同一规划器在学习和遗忘后重新查询权限，遗忘前的购买计划不再有效。 |
| 满箱 | 放不下玻璃瓶时改选另一条配方，技术变化后旧计划不可提交。 |
| 满包 | 背包预览和实际交付均改用无需返还玻璃瓶的配方。 |

测试入口见 [CrateGameTests](../src/gameTest/java/dev/createemc/CrateGameTests.java) 和 [BackpackGameTests](../src/gameTest/java/dev/createemc/backpack/BackpackGameTests.java)。原有 103 项回归继续覆盖个人定价、外部模组配方、技术权限、分数加工余量、整桶、容器、概率成本、技术书及能量设备等行为。

## 实现与限制

- 库存分配参考 [BeyondDimensions 的 RecipeFillPlan](https://github.com/Frostbite-time/BeyondDimensions/blob/fd9e140e58b546abba6905772a531ef1f6b610f4/src/main/java/com/wintercogs/beyonddimensions/client/recipe/RecipeFillPlan.java)。需求合并和有界分支搜索参考 [Beyond Craftlines 的 26.3 实现](https://github.com/AmicBeam/beyond_craftlines/tree/codex/port-minecraft-26.3/versions/26.3/src/main/java/com/amicbeam/beyondcraftlines/common/crafting)。代码按本模组的物品、权限和结算模型独立实现，不依赖这两个模组。
- 每轮搜索最多使用 4,096 个工作单位，同时限制配方深度及递归调用层数。预览找不到完整方案时可以再做一轮缺料推算。背包一次交付的多轮试算共用 8,192 个工作单位。复杂路线可能触限，已找到的可交付方案不保证全局最便宜。工作单位不等同于服务器耗时。
- 清单按整张蓝图估算，实际发射逐次规划和结算。各次的库存、知识、余料和加工余量可能变化。
- 日志仍有 Create 燃料标签弃用提示、前置模组加载警告、Equivox 更新检查器找不到 `VersionChecker` 和未安装可选模组的映射提示。服务端测试正常完成。
- 本轮没有启动图形客户端、安装到独立整合包或进行长期多人压力测试。
