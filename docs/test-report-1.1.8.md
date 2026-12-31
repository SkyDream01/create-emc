# Create: EMC 1.1.8 服务端回归记录

本版以 Minecraft 1.21.1 的 `375d700` 为基线，移植 Minecraft 26.3 分支 `6e40b79` 的自动制造规划。1.21.1 保留 ProjectE、NeoForge 物品处理器和本版工作台配方接口。

## 验证环境与命令

Windows、JDK 21.0.12.1、NeoForge 21.1.268、Create 6.0.10、ProjectE 1.1.0。测试使用独立目录和已缓存的依赖。

```powershell
.\gradlew.bat --offline jar --rerun build clientTestClasses runGameTestServer -PgameTestDir=build/sync118-gametest
```

## 验证结果

- 服务端 115 项 GameTest 全部通过，结果见 `build/sync118-gametest/logs/latest.log`。
- `verifyModJar` 检查了 63 个 JSON 文件、中英文各 250 条翻译、关键类和测试资源隔离。两个版本的 19 个生存配方使用各自的物品标识和配方格式，图案、原料、所需储能和产物一致。
- `build/libs/create-emc-1.1.8.jar` 的 SHA-256 为 `a436701c4d2182c117b08f7f1ae0274569a72005e4b76ab8724f0cbe1d2b3092`。
- 客户端测试代码已编译。本轮未启动图形客户端，也未进行长期多人压力测试。

| 测试入口 | 通过数 | 重点 |
| --- | ---: | --- |
| [板条箱与蓝图大炮](../src/gameTest/java/dev/createemc/CrateGameTests.java) | 57 | 真实蓝图补料恢复、多目标材料分配、整单扣费、工具磨损、库存替换、重叠标签、混合批次、循环与深度限制、知识变化和满箱改选 |
| [能量背包](../src/gameTest/java/dev/createemc/backpack/BackpackGameTests.java) | 22 | 满包时预览与交付选择相同配方，过期订单、加工余量和能量之星结算 |
| [能量设备](../src/gameTest/java/dev/createemc/energy/EnergyGameTests.java) | 28 | 设备拆除后的样品和能量之星掉落、应力缓冲教程、流体和动力结算 |
| [技术与进度](../src/gameTest/java/dev/createemc/tech/TechnologyGameTests.java) | 5 | 技术书配方、技术授权与存档 |
| [板条箱菜单](../src/gameTest/java/dev/createemc/crate/CrateMenuGameTests.java) | 3 | 目标操作权限、预览回复和大额余额同步 |

## 实现与限制

- 库存分配参考 [BeyondDimensions 的 RecipeFillPlan](https://github.com/Frostbite-time/BeyondDimensions/blob/fd9e140e58b546abba6905772a531ef1f6b610f4/src/main/java/com/wintercogs/beyonddimensions/client/recipe/RecipeFillPlan.java)。需求合并和有界分支搜索参考 [Beyond Craftlines 的 26.3 实现](https://github.com/AmicBeam/beyond_craftlines/tree/codex/port-minecraft-26.3/versions/26.3/src/main/java/com/amicbeam/beyondcraftlines/common/crafting)。代码按本模组的物品、权限和结算模型独立实现，不依赖这两个模组。
- 每轮搜索最多使用 4,096 个工作单位，同时限制配方深度及递归调用层数。预览找不到完整方案时可以再做一轮缺料推算。背包一次交付的多轮试算共用 8,192 个工作单位。复杂路线可能触限，已找到的可交付方案不保证全局最便宜。工作单位不等同于服务器耗时。
- 清单按整张蓝图估算，实际发射逐次规划和结算。各次的库存、知识、余料和加工余量可能变化。
