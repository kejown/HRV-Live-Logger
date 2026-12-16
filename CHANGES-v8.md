# v8 交付说明：指标说明 + 个人基线健康提醒

- 基线：v7 / v2.0（`main`，`a64a3a2`）
- 本目录：`HRVLiveLogger_v8_glossary`，git worktree，分支 `v8-hrv-glossary`
- 版本：versionCode **5** / versionName **2.1**
- 范围：只做"专业名词通俗解释"和"基于个人历史的恢复/健康提醒"；
  导出格式、数据库 schema、逐拍入库、协议层都没动

## 1. 指标说明（`hrv/HrvGlossary.kt`）

HRV 卡底部的 **「这些指标是什么意思？」** 和会话 HRV 弹窗的 **「指标说明」** 都能打开同一个弹窗，
把界面里出现的每个缩写翻译成大白话：

| 术语 | 通俗名 | 一句话解释 |
|---|---|---|
| HRV | 心率变异性 | 两次心跳间隔的细微变化；越丰富通常越放松，看长期趋势 |
| Mean RR | 平均心跳间隔 | 相邻心跳平均隔多少毫秒；1000ms ≈ 60 次/分钟 |
| SDNN | 间隔波动程度 | 整段记录的整体起伏，受记录时长影响 |
| RMSSD | 相邻跳动差异 | 逐拍比较间隔差多少，常用来看休息和恢复 |
| pNN50 | 大幅波动占比 | 相邻间隔差超过 50ms 的比例，越高越放松 |
| SD1 / SD2 | 散点图短轴/长轴 | 短轴反映瞬间变化，长轴反映整体变化 |
| CVNN | 相对波动 | SDNN ÷ 平均间隔，方便跨平均心率比较 |
| 疑似伪影 | 异常跳动次数 | 相邻变化 >35% 的拍数，常见于电极松动/漏拍，只统计不删 |
| 样本数 n | 参与计算的拍数 | 少于 20 拍时只提示"样本不足" |

弹窗末尾固定带一句"以上说明仅用于帮助理解，不构成医疗建议"。

## 2. 个人基线提醒（`hrv/HrvBaseline.kt` + `MainViewModel`）

**计算规则（纯函数、可单测）：**

- 只看**同标签**（REST / ACTIVE / EXERCISE / 自定义）的**已结束**会话，避免把运动和静息混在一起；
- 取最近 **10** 次可靠会话（≥20 拍）的 RMSSD / SDNN **中位数**作为个人基线；
- 至少需要 **3** 次同类历史会话才生成基线，否则显示"基线建立中（已有 N 次）"；
- 本次 RMSSD ≤ 基线的 **75%** → 偏低提醒；≥ 基线的 **140%** → 偏高提示；其余为平稳；
- 本次样本不足（<20 拍）或疑似伪影占比 **>10%** → 只提示数据质量，不下恢复结论；
- 所有结论都标注"非医疗建议"。

**界面位置：**

1. **主界面 HRV 卡底部**：分隔线下方一行"上次记录 · …"，按等级用灰/绿/橙配色；
2. **停止记录后的会话 HRV 摘要**：数字下方多一段基线评估（偏低/平稳/偏高/基线建立中）；
3. **历史会话 → 查看 HRV 详情**：同样带基线评估段落；
4. 会话 HRV 计算按会话缓存（已结束会话的 RR 不会变），避免每次切换重复读库。

## 3. 验证（PC 第一级）

| 项 | 结果 |
|---|---|
| 单元测试 | **104，0 失败**（v7 的 93 + 8 条基线规则 + 3 条词条完整性） |
| lint | **0 error / 58 warning**（warning 主要是依赖有新版提示，非本次代码问题） |
| `assembleDebug` | 成功，6.19 MB（versionCode 5 / versionName 2.1） |
| APK sha256 | `8B4C2C04…5749C2` |
| 真机 | **未验证**（本机无设备）：弹窗排版、提醒文案观感需要装机确认 |

测试覆盖：同类标签过滤、至少 3 次基线、最近 10 次中位数、75%/140% 阈值两侧、
伪影 >10% 与样本不足降级、词条完整性（每个显示过的缩写都有解释）。

## 4. 已知限制

- 没有做人群常模评分（没有年龄/最大心率输入，也不做医疗结论），只和你自己的历史比；
- 基线按标签分组：如果平时一直用默认 REST，才能跨会话比较；换成自定义标签会单独建组；
- 会话摘要/主界面提醒只反映**最近一次已结束会话**；正在记录时不会实时弹健康提醒；
- 主界面图 `assets/screenshot.png` 仍是 v2.0 的渲染图，没重新画。

## 5. 本机复现

```powershell
$env:JAVA_HOME   = "E:\dsh workspace\.tools\jdk17\jdk-17.0.21.1+2"
$env:ANDROID_HOME = "E:\dsh workspace\.tools\android-sdk"
$env:ANDROID_USER_HOME = "E:\dsh workspace\.tools\android-home"
$env:GRADLE_USER_HOME  = "E:\dsh workspace\.tools\gradle-home"
$env:JAVA_TOOL_OPTIONS = '-Djava.io.tmpdir="E:\dsh workspace\.tools\tmp"'

cd E:\dsh workspace\HRVLiveLogger_v8_glossary
.\gradlew.bat :app:testDebugUnitTest --no-daemon
.\gradlew.bat :app:assembleDebug     --no-daemon
.\gradlew.bat :app:lintDebug         --no-daemon
```
