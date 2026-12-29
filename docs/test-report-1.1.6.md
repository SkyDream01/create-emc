# Create EMC 1.1.6+mc26.3 回归记录

基于 `mc1.21.1` 的 `657c4f3` 和工作区内 1.1.6 的改动及新增文件移植。测试使用 Minecraft 26.3、JDK 25.0.3、NeoForge 26.3.0.118、Create: Adapted 6.0.11-adapted-99.99-fix4（文件 10190479）、Equivox（文件 9409456，加载器报告 1.4.0）和官方 Create 6.0.10 外部素材。

`fullTest -PbackpackClientTest=true` 通过，服务端 102/102 项、客户端 15/15 步通过。客户端标记为 `passed`，已查看第三人称穿戴、自动制造、储物页和思索教程截图。

## 服务端

源端 101 项全部保留，26.3 分支另有一项设备槽位掉落测试。

| 测试组 | 通过数 | 检查内容 |
| --- | ---: | --- |
| [板条箱、配方和蓝图大炮](../src/gameTest/java/dev/createemc/CrateGameTests.java) | 45 | 19 个生存配方、20 个创造栏物品、个人报价、结算、自动化、工具耐久、非正数需求、物料清单与实际发射 |
| [能量设备](../src/gameTest/java/dev/createemc/energy/EnergyGameTests.java) | 28 | 流体、动力、热量分配、掉落、异常储能与分数容量 |
| [能量背包](../src/gameTest/java/dev/createemc/backpack/BackpackGameTests.java) | 21 | 空包定价、合成限制、满包交付、过期订单、加工余额、背包穿戴和掉落、充能与回收 |
| [技术书与进度](../src/gameTest/java/dev/createemc/tech/TechnologyGameTests.java) | 5 | 12 本书的阵列、星级、满充要求、制造权限及 4,096 种技术组合的存档读写 |
| [板条箱菜单](../src/gameTest/java/dev/createemc/crate/CrateMenuGameTests.java) | 3 | 箱主与距离校验、预览消息、64 位余额 |

- 满包时，光标已有 54 块木板、库存中有 4 根原木，可再交付 8 块木板。Shift 制造可以消耗 3 根原木腾出一格并放入 12 块木板。无法交付时保留材料和余额。
- 当能量之星还可容纳 1.5 EMC 时，炼金台只扣 1 EMC。取出后保留小数余量，再次插入不扣款。负数、超容量储能不能供能或回收。背包配方拒绝带有分数余量的星和装有物品的板条箱。
- 初级书使用普通工作台，中、高级书使用真实的动力合成输入，分别为 9 格和去掉四角的 21 格。任意一颗星少 1 EMC、缺失或等级错误均拒绝。动力合成技术解锁后可自动制造中、高级书。能量背包只能在实体动力合成器装配，解锁并学习后才可兑换空包。
- 配方收支覆盖 14 种技术状态，共核对 24,868 条路线记录，包含不同状态下的重复配方。未解锁时为 1,683 条，全技术时为 2,385 条。

## 客户端与发布包

[客户端检查](../src/clientTest/java/dev/createemc/ClientSmokeTest.java)核对 20 个物品及 24 个方块状态的模型、纹理和技术书浮雕。[背包交互检查](../src/clientTest/java/dev/createemc/backpack/BackpackClientTest.java)在独立超平坦世界中操作中文界面，覆盖生存与创造模式的物品栏、穿戴和手持打开、转化与储物切页、拒绝无价物品、充能、自动制造预览和 Ponder。花费 16 EMC 时，单价 1 和 2 的可兑换数量从 64 和 32 同步更新为 48 和 24。

[发布包检查](../gradle/verification.gradle)核对模组版本、正式配方、背包资源、84 个 JSON 或动画元数据文件、中英文各 246 条翻译及占位符。另对 JAR 逐项验证 ZIP 完整性、136 个 Java 25 类、123 个正式资源、20 个 Mixin 和 8 个 Ponder 结构，未包含测试类、测试配方、测试结构或外部素材包。

JAR 大小为 448,881 字节，SHA-256 为 `9691757c46e525826817b3f8cc8f0a1dafac98c25d75b0330068ddc8631d7898`。

## 复测

准备好 [README](../README.md#从源码构建) 中的客户端素材后，在仓库根目录使用 JDK 25 执行以下命令。Linux 或 macOS 使用 `./gradlew`。

```powershell
./gradlew.bat fullTest -PbackpackClientTest=true -PgameTestDir=build/qa116-gametest
```

发布包位于 `build/libs/create-emc-1.1.6+mc26.3.jar`。服务端报告位于 `build/qa116-gametest/create-emc-gametest-report.xml`。客户端结果写入 `build/client-test/smoke-result.txt`，截图保存在同目录的 `backpack-*.png`。

## 边界与已知问题

- 按原有锌和黄铜定价，100% 回收时兑换 9 粒需 126 EMC，合成一锭可回收 128 EMC。收支测试保留这两条例外。
- Create 的旧燃料标签产生弃用警告。前置模组日志包含 `@OnlyIn`、`logoFile`、Equivox 更新检查器缺少 `VersionChecker`、部分转换规则和纹理缺失等信息。
- GameTest 与图形客户端由 NeoForge 开发运行配置加载。未进行独立整合包安装、长期多人联机或大型工厂压力测试。
