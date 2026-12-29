# Create EMC 1.1.6 回归记录

在 Minecraft 1.21.1、JDK 21、NeoForge 21.1.268、Create 6.0.10 和 ProjectE 1.1.0 下运行完整回归。服务端 101 项 GameTest 和客户端 15 个背包交互步骤全部通过。客户端和服务端均加载了 `create_emc` 1.1.6。

## 服务端

| 用例 | 数量 | 重点检查 |
| --- | ---: | --- |
| [板条箱、配方与蓝图大炮](../src/gameTest/java/dev/createemc/CrateGameTests.java) | 45 | 生存配方、自动制造、物料清单、耐久消耗与实际发射 |
| [能量设备](../src/gameTest/java/dev/createemc/energy/EnergyGameTests.java) | 27 | 流体、动力、加热、异常储能与小数余量 |
| [能量背包](../src/gameTest/java/dev/createemc/backpack/BackpackGameTests.java) | 21 | 满包交付、过期订单、充能与回收、穿戴和掉落 |
| [技术书与进度](../src/gameTest/java/dev/createemc/tech/TechnologyGameTests.java) | 5 | 12 本书的布局和满星要求、4,096 种普通技术组合的存档读写 |
| [板条箱菜单](../src/gameTest/java/dev/createemc/crate/CrateMenuGameTests.java) | 3 | 权限、预览消息和 64 位余额 |

满包制造测试检查两种情况。鼠标上已有 54 块木板，库存已满且还有 4 根原木时，可以制造并交付 8 块木板。物品栏仅有一格可通过消耗 3 根原木腾空时，Shift 制造可直接将 12 块木板放入该格。交付失败时不扣费、不消耗原料。

充能测试将一颗还可容纳 1.5 EMC 的星从马达转入炼金台，验证只扣 1 EMC，重新放入时不重复扣款。负数和超容量储能不参与供能或回收。

## 客户端与发布包

图形客户端检查了 20 个物品模型和 24 个方块状态。在独立超平坦世界中验证了背包穿戴、存取、转化、充能、自动制造预览及 Ponder 教程。发布包 `build/libs/create-emc-1.1.6.jar` 通过版本、测试文件隔离、63 个 JSON 或动画元数据文件及中英文各 246 条翻译检查。

## 复测与边界

在 Windows 仓库根目录使用 JDK 21，执行以下命令。Linux 和 macOS 将 `./gradlew.bat` 换为 `./gradlew`。

```powershell
./gradlew.bat fullTest -PbackpackClientTest=true -PgameTestDir=build/regression-qa
```

配方收支测试覆盖 14 种技术状态。同一条配方可能在多个状态下重复计入。按既定定价，锌和黄铜在 100% 回收时每 9 粒合成一锭可多得 2 EMC。未覆盖长时间多人联机和第三方整合包。
