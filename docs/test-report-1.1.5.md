# Create EMC 1.1.5+mc26.3 回归记录

本次迁移覆盖 `mc1.21.1` 的 `657c4f3`，并保留 26.3 原有的设备槽位掉落测试。`fullTest` 通过，服务端 74 项测试全部通过，客户端检查了 19 个物品和 24 个方块状态。

测试环境为 Minecraft 26.3、JDK 25、NeoForge 26.3.0.118、Create Adapted 99.99-fix4（文件 10190479）和 Equivox（文件 9409456）。客户端使用官方 Create 6.0.10 素材。

## 服务端

| 测试组 | 通过数 | 核对内容 |
| --- | ---: | --- |
| [板条箱与配方](../src/gameTest/java/dev/createemc/CrateGameTests.java) | 43 | 18 个生存配方、19 个创造栏物品、定价同步、炼金台、自动化、加工余量、大炮清单与发射 |
| [能量设备](../src/gameTest/java/dev/createemc/energy/EnergyGameTests.java) | 25 | 流体读写、管道事务、设备掉落、动力网络、加热器、锅炉、工作盆和供能 |
| [菜单与网络消息](../src/gameTest/java/dev/createemc/crate/CrateMenuGameTests.java) | 3 | 箱主和距离限制、样品槽保护、预览消息往返与乱序响应、64 位余额 |
| [技术与存档](../src/gameTest/java/dev/createemc/tech/TechnologyGameTests.java) | 3 | 12 项普通技术的全部 4,096 种组合存取、单项禁用、全技术之书停用与恢复 |

- **结算与供料**　拒绝非正数提取、负数制造需求和越界槽位。零需求保持库存不变。蓝图大炮结算前重新检查组件，失败时退回外部材料。满箱仅按剩余空间兑换和扣费。
- **拆除与重新放置**　板条箱单独保存缓冲 EMC 及燃料、流体份额，未用完的燃料可跨存档继续加工。默认空设备可堆叠，余液、回收模式和转速按需保留。拆除后的旧接口不能继续转移物品、流体或 EMC。
- **个人价格与技术**　学习后更新报价和预览。忘记物品后，普通点击和 Shift 点击都会复核知识。改名不能绕过回收限制。禁用某项技术后，预览不会推荐无法学习的书。
- **配方收支**　未解锁、逐项单独解锁和全技术共 14 种状态，核对 24,863 条可计价路线记录，含跨状态重复项。未解锁时检查 1,683 条，单独切割时 1,852 条，全技术时 2,379 条。可逆批量配方另用测试配方验证泥土的价格和学习流程。

## 客户端与发布包

[客户端检查](../src/clientTest/java/dev/createemc/ClientSmokeTest.java) 加载正式数据包并初始化物品组件，无需创建存档。检查物品名称、模型面、纹理和各技术书浮雕的位置，向图形客户端提交物品和技术进度图标，完成渲染帧后退出。技术书和制造组件通过物品图集中的别名共用方块金属纹理，避免单个模型混用两个图集。

[发布包检查](../gradle/verification.gradle) 验证版本、81 个 JSON 或动画元数据文件、中英文各 173 条翻译及占位符，确认未打入测试类或测试资源。本次另核对 JAR 完整性、117 个无需替换版本号的资源和 20 个 Mixin 类。

## 已知限制

- 锌和黄铜沿用原定价。默认价格且回收率为 100% 时，兑换 9 粒花费 126 EMC，合成一锭可回收 128 EMC。收支测试单独核对这两条例外。
- Create 的旧燃料标签已有弃用警告。前置模组还会报告 `@OnlyIn`、`logoFile`、Equivox 更新检查器缺少 `VersionChecker`、部分转换规则与纹理加载异常。上述日志没有阻止本次测试通过。
- 未做多人长时间联机、第三方整合包兼容性或大型工厂压力测试。客户端检查没有逐一操作所有界面。

## 复测

按 [README](../README.md#从源码构建) 准备官方 Create 素材后，执行 `./gradlew.bat fullTest -PgameTestDir=build/qa-gametest`。无图形环境时执行 `./gradlew.bat build runGameTestServer -PgameTestDir=build/qa-gametest`。Linux 和 macOS 使用 `./gradlew`。

服务端报告位于 `build/qa-gametest/create-emc-gametest-report.xml`。客户端成功标记为 `build/client-test/smoke-result.txt` 中的 `passed`。
