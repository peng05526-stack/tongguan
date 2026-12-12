# 与上游的差异清单

| 项 | 内容 |
|---|---|
| 上游仓库 | <https://github.com/osfans/trime> |
| 上游许可 | GPL-3.0-or-later |
| 本仓库 | <https://github.com/peng05526-stack/tongguan-rime> |
| 取得时间 | 2026-12（上游 `main`） |
| 最后更新 | 2026-12-11 |

本分支修改过的上游文件都在文件头加了 GPLv3 §5(a) 要求的「已修改」声明与日期。
以下是完整清单，路径均相对于 `app/src/main/`（除非另注）。

---

## 新增文件（本 fork 独有，并非修改上游）

| 文件 | 作用 |
|---|---|
| `java/com/osfans/trime/ui/main/YushuNvBenweiActivity.kt` | 「同步词表更新」页：看条数、上次更新时间、手动拉取、诊断 |
| `java/com/osfans/trime/ui/main/YushuMyDictActivity.kt` | 「自己的词表」页：个人规则编辑、输入时实时查重 |
| `java/com/osfans/trime/ui/main/YushuMarketActivity.kt` | 内置网页窗口（媎文 / 用字复议） |
| `java/com/osfans/trime/ui/main/YushuModelsActivity.kt` | 本地语音模型页 |
| `java/com/osfans/trime/ui/main/YushuCloudActivity.kt` | 云端语音模型页（填 API Key、查余额） |
| `java/com/osfans/trime/ui/main/YushuServerActivity.kt` | 「我的服务器」页 |
| `java/com/osfans/trime/ui/main/settings/SchemeAndDictFragment.kt` | 「方案与词典」合并页（两个页签） |
| `java/com/osfans/trime/util/NvBenwei.kt` | 女本位词表核心：加载、两层合并、替换、同步 |
| `java/com/osfans/trime/voice/PredictionStore.kt` | 词频预测与「上一个词 → 这个词」学习 |
| `java/com/osfans/trime/voice/HubConfig.kt` | 自建服务器地址与令牌 |
| `java/com/osfans/trime/voice/CloudKey.kt` | 云端语音 API Key 存储 |
| `java/com/osfans/trime/voice/VoicePrefs.kt` | 语音相关偏好 |
| `java/com/osfans/trime/ime/clipboard/*` | 剪贴板加强（时间分组、不限条数、可搜索） |
| `assets/shared/opencc/nvbenwei.json` | OpenCC 配置，指向 `nvbenwei.txt` |
| `assets/shared/opencc/nvbenwei.txt` | 内置的初始替换表 |
| `.github/workflows/release.yml` | 打 tag 自动构建并发布 APK（见下） |

## 修改过的上游文件

每条都注明**上游原路径**与**改了什么**。

### `java/com/osfans/trime/ime/core/TrimeInputMethodService.kt`

- 语音/手写上屏后过 `NvBenwei.apply()` 做女本位替换（上游直接 `commitText`）
- `commitText()` 里接入 `PredictionStore` 词频学习与下词预测
- **性能修正**：`updateComposingText()` 不再每键调 `getSelectedText(0)`
  （该调用是跨进程 IPC，WebView 里要走 JS 同步取选中态，导致网页输入框每键延迟）；
  同时去掉只有一次 `setComposingText` 时多余的 `beginBatchEdit/endBatchEdit`
  → 每键 IPC 从 4 次降到 1 次

### `java/com/osfans/trime/ui/main/MainFragment.kt`

- 增加入口：媎文 / 用字复议 / 同步词表更新 / 自己的词表 / 本地语音模型 / 云端语音模型 / 我的服务器
- 把上游分开的「输入方案」与「用户词典」两个入口合并成一个「方案与词典」

### `java/com/osfans/trime/ui/main/NavigationRoute.kt`

- 增加 `SchemeAndDict` 目的地与 `SchemeAndDictFragment` 注册

### `java/com/osfans/trime/ui/main/settings/schema/SchemaListFragment.kt`

- 列表为空时给出说明页 + 「重新部署」按钮（上游只会显示一个空白列表）
- 修编辑按钮死锁：上游条件是 `enabled.isNotEmpty()`，
  一个方案都没启用时就不给编辑按钮，于是「空 → 无按钮 → 加不了 → 永远空」，
  改为 `available.isNotEmpty()`

### `assets/shared/rime_ice.schema.yaml`

- 加 `simplifier@nvbenwei` 滤镜（在 emoji 之前）
- 加 `nvbenwei` 开关（默认女本位）

### `assets/shared/default.yaml`

- `schema_list` 调整为 `rime_ice` / `t9` / `double_pinyin`

### `assets/shared/tongwenfeng.trime.yaml`

- 功能键栏去掉重复的剪贴板图标
- 空格键标签从「🎤」改回「空格」（长按仍是语音输入）

### `AndroidManifest.xml`（在 `app/src/main/` 下）

- 注册本 fork 新增的 Activity（`exported=false`）

### `app/build.gradle.kts`（在 `app/` 下）

- `applicationId = "com.tongguan.trime"`（`namespace` 保持 `com.osfans.trime` 不变，
  以便与上游版本共存安装）
- 增加构建常量：`YUSHU_HUB`（中央站地址）、`YUSHU_TOKEN`

---

## 说明

- `app/src/main/jni/` 下的第三方依赖（librime、boost、opencc、sherpa-onnx）
  **不在本仓库内**（600 MB+，且是上游 submodule / 下载解压产物），
  需要按上游 Trime 的说明单独准备。
- `app/src/main/assets/` 下的词库（`cn_dicts/*.dict.yaml`）与语音模型
  体积较大，按上游方式处理。
