# 内核单独一项：加速不变调内核的指纹与接口清单

> 本文件只含**指纹（大小 + sha256）与接口清单**，不含任何闭源二进制。
> 内核本体（`assets/mgba-core.7z`、各 `.so`、APK）是原作者闭源产物，**不上传公开仓**——上传即分发。评审者凭本清单即可判断原理、接口契约与风险；如需某项进一步证据，请在 issue 点名，我们脱敏后补。
> 证据基线：自用改包 v33（versionCode 1901），APK sha256 `0c673ec49fa736bf386a0b84dd4fbc29f6e993893331d24b707af93d939795d0`，26,060,509 字节。以下指纹均从该包只读提取核实。

---

## 1. 这就是我们需要的那个内核：身份核实

项目唯一核心是「游戏加速、音乐（BGM）不加速」：倍速时 BGM 音高与节奏保持 1 倍。上游开源 mGBA / Retra 都没有此功能（快进声音随游戏压缩变尖）。

核实结论：**v33 包内确为带不变调的那套内核三件套**，证据如下，逐项实测、无缺项：

1. **core 侧独立 BGM 渲染**：`assets/mgba-core.7z` 内 4 个 ABI 的 `libmgba_libretro_android.so` 全部导出 `retro_bgm_configure`、`retro_bgm_configure_playback`、`retro_bgm_render`、`retro_bgm_set_main_output_optimization`、`retro_bgm_main_output_suppressed`，且有内部符号 `GBABgmRender`、`GBABgmOnWrite`、`GBABgmOnJump`、`GBABgmSetEnabled`、`GBABgmReset`、`GBABgmSuspend`、`GBABgmDeinit`、`GBABgmPsgMask`、`GBAAudioFlushBgmOutput`、`GBAAudioSetBgmOutputOptimization`。上游 mGBA 无此接口面。
2. **混音/快进调度层**：各 ABI 的 `liblibretrodroid.so` 全部含字符串 `retro_bgm_*`（同上五项）、`mgba_bgm_realtime`、`[FastForwardScheduler] mode=%s target=%.2fx outputTarget=%.1fHz`，导出符号 `Audio::setBgmActive`、`Audio::writeBgm`、`Audio::mixBgm`、`Audio::getBgmFramesNeeded`、`LibretroDroid::replenishBgmAudio`、`Environment::isRealtimeBgmEnabled`；NEEDED 含 `libOpenSLES.so`。
3. **设置开关下发**：`classes.dex` 含 `mgba_bgm_realtime`（core option 名）、`isRealtimeBgmEnabled` / `setRealtimeBgmEnabled`（`settings.AdvancedAppSettings` 方法面）、`ITEM_FASTFORWARD_BGM` / `ITEM_FASTFORWARD_SPEED` / `ITEM_FASTFORWARD_TRIGGER`、`DisplayFramePacer.preferredFastForwardRate`。
4. **解压组件**：各 ABI 的 `libemulatorcomponent.so` 含 `NArchive` 符号，实为 7z 解压组件（运行时解压 core），非 core 本体。

## 2. 三件套构成与依赖链

```
┌─────────────────────────────┐
│ ① 改版 mGBA core            │  assets/mgba-core.7z（运行时解压）
│    BGM 独立渲染管线          │  导出 retro_bgm_* 供混音层 dlsym
│    GBABgmRender/OnWrite/... │
└──────────────┬──────────────┘
               │ retro_bgm_render / configure / main_output_suppressed
┌──────────────▼──────────────┐
│ ② LibretroDroid native      │  lib/<abi>/liblibretrodroid.so
│    快进调度 + BGM 混音       │  FastForwardScheduler 调度倍速，
│    replenishBgmAudio 补帧    │  主输出抑制、BGM 按真实时间补帧混入
│    Audio::mixBgm/writeBgm   │  输出经 OpenSL ES
└──────────────┬──────────────┘
               │ isRealtimeBgmEnabled / core option mgba_bgm_realtime
┌──────────────▼──────────────┐
│ ③ Java 框架层               │  classes.dex
│    开关存储与下发、快进档位   │  AdvancedAppSettings、ITEM_FASTFORWARD_*
└──────────────┬──────────────┘
               │ 只发调速命令 setFastForwardSpeed（1→2→3→4 循环）
┌──────────────▼──────────────┐
│ ④ 自研前端（classes3.dex）  │  只发命令，不参与音频；删之只丢调速入口
└─────────────────────────────┘
```

判定：**不变调是「内核 + 前端框架层」的算法，配置只负责开关下发**，不是自研前端的功能。

## 3. 文件指纹表（v33 基线）

### 3.1 core 包

| 文件 | 大小（字节） | sha256 |
|---|---|---|
| `assets/mgba-core.7z` | 2,087,185 | `aec6283e8b4fc5131a45f0d58643eac51df1f59010ba69416fa471451c722f5d` |

7z 内清单（解压只读核查，固实 LZMA，解压总长 12,489,984 字节）：

| 7z 内文件 | 解压大小（字节） | sha256 |
|---|---|---|
| `arm64-v8a/libmgba_libretro_android.so` | 3,767,344 | `04c42603c9156560dd6781c038f26f8d05b4890a6a2457aa760bccc904ca0f2c` |
| `armeabi-v7a/libmgba_libretro_android.so` | 2,181,372 | `1c94e8fef56eccd010817dbd549bb62d80bf7201469356d78d7af2b3c35a1bda` |
| `x86/libmgba_libretro_android.so` | 2,734,500 | `a5a282d51b2ccb75212a4d790c4fcc0a4651d47e77f9300b86070cbd439722ea` |
| `x86_64/libmgba_libretro_android.so` | 3,806,768 | `0ff56a51c84e394a8c80e1ed5ff34438343bf54ee58dcc8c102a1246eac60396` |

（另有 4 个空目录条目：`arm64-v8a/`、`armeabi-v7a/`、`x86/`、`x86_64/`。core 的 NEEDED：`libm/libz/libdl/libc`。）

### 3.2 混音/调度库与解压组件

| 文件 | 大小（字节） | sha256 |
|---|---|---|
| `lib/arm64-v8a/liblibretrodroid.so` | 1,558,920 | `d94efbd3521331385ab05650ebc37268b9e910f8e11e5e876047c2db08008e93` |
| `lib/armeabi-v7a/liblibretrodroid.so` | 1,066,828 | `ec9cd9c59bb6233dc7cba53c0b904aed5bc8a862103149b8e727ed5b913a0a9f` |
| `lib/x86/liblibretrodroid.so` | 1,591,140 | `d94ea1f6319e6f855e53c138da3528551f1904ee9a8823a533b8cbb3d4097b6b` |
| `lib/x86_64/liblibretrodroid.so` | 1,723,048 | `292d438df937ef0f0fe4cb7de72884a077378af8f52b5718661aea50b5c19573` |
| `lib/arm64-v8a/libemulatorcomponent.so` | 1,986,584 | `0f9a05d9d91184210baa8750c4ee91d19870416bb20366da14e3201277382a85` |
| `lib/armeabi-v7a/libemulatorcomponent.so` | 1,346,036 | `06ab00df18b9503599072c0e1502fddbb2eae5819695bb45ec0d5d3953b18153` |
| `lib/x86/libemulatorcomponent.so` | 1,961,436 | `ccc4b4b1c92b6d94f868e53ab26b5a9fdd5edbc1d4f21f546c702df6166eb61b` |
| `lib/x86_64/libemulatorcomponent.so` | 1,982,160 | `92f02bce27806e2bd1553e2dd8ce837d9cb78c075072cd38c8d8d08f81868bd1` |

### 3.3 dex（构建哈希清单，节选）

| 文件 | 大小（字节） | sha256 |
|---|---|---|
| `classes.dex`（原框架层，含开关下发） | 9,268,952 | `b8f0b861435164db52d3c464e55edafd3b7690da15e2549189f970ef0660b776` |
| `classes2.dex` | 2,274,972 | `aaf8a7e3fb5946a7d00beb7004775af2482be90cddcb96b54003cc7208ab3dfd` |
| `classes3.dex`（自研前端） | 826,804 | `4aea8197e80ef60dade9bc8213da69dbd1c8af081ec4649654d8f931e0e33d40` |
| APK 整体（v33） | 26,060,509 | `0c673ec49fa736bf386a0b84dd4fbc29f6e993893331d24b707af93d939795d0` |

## 4. 接口符号表

### 4.1 core 导出（4 个 ABI 一致，动态符号表实测）

| 符号 | 推断职责（名称语义，未证参数） |
|---|---|
| `retro_bgm_configure` | 配置 BGM 管线 |
| `retro_bgm_configure_playback` | 配置 BGM 播放 |
| `retro_bgm_render` | 渲染一段 BGM 音频 |
| `retro_bgm_set_main_output_optimization` | 主输出优化开关 |
| `retro_bgm_main_output_suppressed` | 查询主输出是否被抑制 |
| `GBABgmRender` / `GBABgmOnWrite` / `GBABgmOnJump` | BGM 渲染 / 寄存器写钩子 / 跳转钩子 |
| `GBABgmSetEnabled` / `GBABgmReset` / `GBABgmSuspend` / `GBABgmDeinit` | 启停与生命周期 |
| `GBABgmPsgMask` | PSG 通道掩码（BGM 与音效分离相关） |
| `GBAAudioFlushBgmOutput` / `GBAAudioSetBgmOutputOptimization` | BGM 输出刷新 / 优化 |

### 4.2 混音层导出（arm64 实测，其余 ABI 字符串一致）

| 符号（demangle） | 推断职责 |
|---|---|
| `libretrodroid::LibretroDroid::replenishBgmAudio()` | 按真实时间补 BGM 帧 |
| `libretrodroid::Audio::setBgmActive(bool)` | BGM 管线激活 |
| `libretrodroid::Audio::writeBgm(const short*, unsigned long, unsigned int)` | 写入 BGM 采样 |
| `libretrodroid::Audio::mixBgm(short*, int, double)` | BGM 混入主输出 |
| `libretrodroid::Audio::getBgmFramesNeeded()` | 查询需补帧数 |
| `Environment::isRealtimeBgmEnabled() const` | 实时 BGM 开关状态 |

日志字符串：`[FastForwardScheduler] mode=%s target=%.2fx outputTarget=%.1fHz`——快进调度器以目标倍速与输出帧率双参数运行。

### 4.3 Java 层标记（classes.dex 字符串实测）

`mgba_bgm_realtime`、`isRealtimeBgmEnabled`、`setRealtimeBgmEnabled`、`ITEM_FASTFORWARD_BGM`、`ITEM_FASTFORWARD_SPEED`、`ITEM_FASTFORWARD_TRIGGER`、`preferredFastForwardRate`。

## 5. 保不变调条件（改版红线）

不动以下三处，新壳只经适配层发调速命令、不自研音频管线：

1. `assets/mgba-core.7z`（core 本体）；
2. `liblibretrodroid.so`（混音/快进调度）；
3. `classes.dex` 里 BGM/快进相关类与 `AdvancedAppSettings.isRealtimeBgmEnabled` 开关下发路径。

误删后果：删/改 core option 下发或开关 → BGM 回到随快进压缩（不变调丢失）；动 core/混音库 → 混音与调度全失甚至崩溃；删自研前端调速入口 → 只丢入口，不丢不变调本身。

## 6. 已知未证（不编造）

- core 内部算法：BGM 音序如何从游戏速度解耦（拦截点、PSG/DirectSound 分离策略）未深逆——只逆向看结构与接口为自用互通，不抄闭源实现。
- 采样率、缓冲区大小、音频时钟源的具体数值（native 内部，静态符号证不了）。
- 切歌延迟、循环漂移、切倍速爆音的量级——须真机量化（证据门：5 分钟 BGM 速度/音高偏差 ±1%、60 秒游戏速度偏差 ±2%）。
- `retro_bgm_*` 各函数的确切参数与调用时序契约（仅名称与存在性已证）。

## 7. 给评审者的问题

1. **原理判断**：凭上述符号面（core 独立 `retro_bgm_render` + `GBABgmOnWrite/OnJump/PsgMask` + 混音层 `replenishBgmAudio/mixBgm` + `main_output_suppressed`），你判断其实现原理最可能是什么？与「影子实例」（第二实例 1 倍速只出声、状态同步灌入）相比，各自的同步/延迟/功耗/覆盖率风险如何？
2. **接口契约风险**：闭源接口无契约、无文档，仅靠符号与字符串。原作者更新/停更/换签名时，哪些信号出现应止损？指纹清单这种证据链够不够，还是必须再补什么？
3. **B 档内嵌可行性**：我们正做「新 Activity 内嵌 GLRetroView 自管生命周期」的最小原型（A 档 Intent 启动旧 EmulatorActivity 已证可行作退路）。从内核依赖链看，B 档最可能在哪一环丢不变调或丢存档？证据门（启停旋转各 20 次零崩溃丢档、速度/BGM 量化偏差、强杀存档在、构建可追溯）还应加什么？
4. **复刻对照**：单独线在开源 mGBA 上以影子实例复刻同等效果（合成信号桌面实测 2/3x 音高节拍不变，真游戏双核心原型进行中，止损线已定）。这条备选值得投入到什么程度？什么结果出现应立即停？
