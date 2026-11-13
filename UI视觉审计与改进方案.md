# UI 视觉审计与改进方案（只读评审，不含代码改动）

> 范围：`src/main/java/com/bankflow/ui` 共 44 个 Java 文件、21958 行；工程总计 161 个文件、51356 行。
> 本轮未修改任何源码、未提交。

---

## 一、结论先行

### 先说一个重要的事实修正

工程**不是**默认 Metal / Nimbus 风格，也**不缺设计令牌**：

- Look&Feel 已是 **FlatLaf 3.4.1（FlatLightLaf）**，见 `pom.xml:120-121`、`AppTheme.java:25`，启动入口在 `BankFlowUI.java:1661`（只有 FlatLaf 加载失败时才回退系统外观，`BankFlowUI.java:1665`）。
- `UIConstants.java` 已有完整令牌体系：**96 个颜色常量**（85 处 `new Color(...)`）、**13 个字体常量 / 9 档字号**、5 档间距、5 档圆角。
- 页签下划线 UI、细滚动条、扁平四态按钮、16px 线性图标、圆角描边、统一弹窗工厂都已自绘完成（`UnderlineTabbedPaneUI`、`UIComponents.FlatButton`、`AppIcons`、`RoundedLineBorder`、`DialogStyle`）。

所以"显旧"的真正来源不是"没有现代底子"，而是**设计系统已经分叉、覆盖不全、语义失序**。这决定了改进方案的重点应是"收口"，而不是"重做"。

### 现在最大的三个视觉问题

1. **表格体系分叉（影响最大）**
   同一条业务链上有两套并行的"标准表格"入口，参数互相冲突：
   - `TabUIHelper.styleDataTable()` 用 **13pt** 正文（`TabUIHelper.java:155-168`）；
   - `UIComponents.styleTable()` 用 **12pt** 正文（`UIComponents.java:247-267`）。
   实际混用：`SummaryFlowPanel.java:304`（13pt）与 `FundBurstPanel.java:526`（12pt）在同一个「银行流水分析」页签组内。表头高度也有 **32 / 36 / 令牌默认** 三档。表格是办案人员盯屏时间最长的视图，这里的差异最容易被感知为"不专业"。

2. **语义色没有收敛，关键状态色对比度不足**
   - 同一个"危险/红"语义至少有 **6 个色值**；"警告橙"3 个；"成功绿"3 个（详见证据 5）。
   - 风险等级文字直接用 `#67C23A / #E6A23C / #F56C6C`（`TabUIHelper.java:71-74`、`UIComponents.java:341-345`），这三色在白底上的对比度按 WCAG 公式估算仅约 **2.2 / 2.2 / 2.9 : 1**，低于正文 AA 要求的 4.5:1。长时间盯屏 + 投屏场景下，这是比"不够现代"更实际的问题。

3. **层次主要靠 1px 细线，缺少第二层表面差**
   `APP_BACKGROUND #F5F5F5`、`SECTION_BG #FAFAFA`、`CARD_BG #FFFFFF` 三层亮度差很小（`UIConstants.java:98-100`）；卡片一律"白底 + 1px 圆角描边、无阴影"（`UIComponents.java:199-207`）。`SHADOW_COLOR` 定义了但**全工程 0 处使用**（`UIConstants.java:142`）。结果是界面"平"而不"旧"：干净但缺少专业工具的分层厚度。

### 最值得先做的一层

**A 层（收口 + 可读性修订）**。B 层的"换底子"其实已经完成，再做等于重复投入；C 层自绘风险高、收益局部。A 层只动渲染与常量，不动布局与数据流，是这一轮唯一适合"低风险换明显收益"的动作。

---

## 二、现状证据（按影响排序）

> 以下均为**读代码确认**的结论，不是凭印象。

### 1. 两套表格样式入口，正文 12pt / 13pt 混用

| 入口 | 正文 | 表头 | 使用方 |
|---|---|---|---|
| `TabUIHelper.styleDataTable`（`TabUIHelper.java:155-168`） | `LABEL_FONT` 13pt | 12pt 粗体、令牌高度 | AddressCollision / Anomaly / Collision / FamilyAsset / FundFlowTracking / IncomeGap / RelatedPerson / Relationship / Teller（约 12 处） |
| `UIComponents.styleTable`（`UIComponents.java:247-267`） | `SMALL_FONT` 12pt | 令牌高度 + 自定义表头渲染器 | ResumeTimelineTab 3 处（`ResumeTimelineTab.java:1948/2070/2288`） |
| 各面板手写 | 12pt 或 13pt | 32 / 36 / 默认 | Affiliation / RelatedParty / FundBurst / TimeCollision / SummaryFlow / Teller |

结果：`BankFlowAnalysisTab` 同组内，`SummaryFlowPanel` 13pt、`FundBurstPanel` 12pt、`IncomeGapPanel` 13pt；视觉上就是"有的页签字大一点、有的小一点"。

### 2. 表头高度三档 + 表头字体四套

- `TimeCollisionPanel.java:475` 与 `:493` 硬编码 **32**。
- `RelatedPartyPanel.java:116` 硬编码 **36**。
- 其余走 `AppTheme.java:85` 的 `TableHeader.height = UIConstants.TABLE_HEADER_HEIGHT`（按字体现算，约 34）。
- `AffiliationPanel.java:74-77` 只设 `LABEL_FONT`（13pt 常规）、`SECTION_BG`、`TEXT_SECONDARY`（#595959），**没设高度、没加粗**；而 `RelatedPartyPanel.java:112-116` 是 12pt 加粗 + `TABLE_HEADER_FG`（#1F1F1F）+ 36 高。两个面板在同一页签内左右并排，表头观感不同。

### 3. 斑马纹两种灰，网格线三种做法

- 斑马纹交替色：`TABLE_ROW_ALT_BG #FCFCFC`（`UIComponents.java:306`、`TellerCollisionTab.java:123`）vs `SECTION_BG #FAFAFA`（`AffiliationPanel.java:85`、`RelatedPartyPanel.java:124`、`FundBurstPanel.java:553`、`AccountProfilePanel.java:148`）。
- 网格线：`TimeCollisionPanel.java:468/487` 直接 `setShowGrid(false)`（完全无线）；`TabUIHelper.java:164-167` 只留横向线 + 1px 间距；`SummaryFlowPanel.java:338-341` 同样只留横线，但外框设为 `null`（`SummaryFlowPanel.java:366`），而其他表用 `BORDER_LIGHT` 直边（`UIComponents.java:238`）。
- 单元格内边距：10 / 12 / 5+10 三种（如 `FundBurstPanel.java:549` 是 0,10；`UIComponents.java:295` 是 0,12；`UIComponents.java:348` 是 5,10）。

### 4. 表格能力不一致（专业感的一部分）

12 处表格设了排序器，其余没有；只有 `TimeCollisionPanel.java:471` 用了 `setAutoCreateRowSorter(true)`。同一产品里"有的表能点表头排序、有的不能"，会被读成"这块没做完"。

### 5. 语义色同义多值（读 `UIConstants.java` 确认）

- 危险红：`DANGER_COLOR #F56C6C`（L27）、`RISK_HIGH_FG #D84814`（L36）、`RISK_SEVERE_FG #C62828`（L38）、`MONEY_OUT_FG #C62828`（L47）、`PROFILE_RED_FG #D32F2F`（L63）、`DETAIL_DANGER_FG #D4380D`（L130）、`STAR_DEEP_RED #B71C1C`（L75）——7 个红。
- 警告橙：`WARNING_COLOR #E6A23C`（L26）、`RISK_MID_FG #B7791F`（L34）、`WARNING_DARK #B45309`（L95）——3 个。
- 成功绿：`SUCCESS_COLOR #67C23A`（L25）、`MONEY_IN_FG #2E7D32`（L45）、`PROFILE_GREEN_FG #388E3C`（L70）——3 个。
- 品牌蓝也有 4 个：`PRIMARY_COLOR #1677FF`（L19）、`TAG_BLUE_FG #1565C0`（L56）、`PROFILE_BLUE_FG #1976D2`（L68）、`STAT_BLUE #2196F3`（L93）。

对办案场景的直接代价：**风险等级之间、风险与金额方向之间的色相区分被稀释**，"一眼分辨风险高低"这个核心诉求反而变弱。

### 6. 风险文字对比度不足（计算推断，非实测）

| 用途 | 色值 | 白底对比度（WCAG 估算） |
|---|---|---|
| 中风险文字 | `#E6A23C`（`UIConstants.java:26`，用于 `TabUIHelper.java:72`） | ≈ 2.2:1 |
| 低风险文字 | `#67C23A`（`UIConstants.java:25`，用于 `TabUIHelper.java:73`） | ≈ 2.2:1 |
| 高/极高文字 | `#F56C6C`（`UIConstants.java:27`，用于 `TabUIHelper.java:71`） | ≈ 2.9:1 |
| 借贷方向"进/出" | 同上（`UIComponents.java:341-345`） | ≈ 2.2–2.9:1 |
| 流出金额（对照） | `#C62828`（`UIConstants.java:47`） | ≈ 5.5:1 ✔ |

注意：这些色当**色块/描边/图标**用是合适的；问题只在于被当作 12–13pt 正文文字用。`UIConstants.java:107` 反而对占位文字做了 4.6:1 的 AA 校验，说明团队已有对比度意识，只是状态文字这一块漏了。

### 7. 令牌"定义即死代码"

- `SHADOW_COLOR`（`UIConstants.java:142`）：全工程 **0 处**使用。
- `RADIUS_XS`（L148）、`RADIUS_XL`（L152）：**0 处**使用。
- `DIVIDER_DARK`（L86）：仅 `SummaryFlowPanel.java:1916` 1 处。
- `VALUE_SM_FONT`（L175）：仅 2 处（`OverviewTab.java:273`、`RelatedPersonAnalysisTab.java:1047`）。

说明令牌集在扩张后没有回收，读代码的人很难判断"到底哪套是准的"。

### 8. HTML 内联色绕过令牌

- `TabUIHelper.java:311/318`：`color:#888` / `color:#333`（硬编码，未用 `TEXT_SECONDARY/TEXT_PRIMARY`）。
- `FundFlowTrackingPanel.java:380-396`：`#d32f2f / #2e7d32 / #f57c00 / #c62828 / #fff3e0 / #ffe0b2` 一整组。
- `FamilyAssetTab.java:320`：空态 `color:#999`。
- `ResumeTimelineTab.java:1374-1381`：`#141414`（等同 TEXT_PRIMARY）与 `#1677ff`（等同 PRIMARY，但写成小写 hex）。
- `RelationshipAnalysisPanel.java:349-387`：`#333 / #1565c0 / #c2185b / #880e4f / #e65100`。

这些位置不受令牌调整影响，改完主色后会出现"新蓝 + 旧蓝"并存的残留。

### 9. 字号阶被局部绕过（未新增字号，但新增了规格）

- `CollisionAnalysisTab.java:912` 与 `:1241`：`LABEL_FONT.deriveFont(BOLD, 14f)`；
- `CollisionAnalysisTab.java:1696`：`VALUE_FONT.deriveFont(BOLD, 16f)`；
- `TimeCollisionPanel.java:475` 等的 32/36 高度同理。

数值本身落在字号阶内，但"在调用点发明规格"会让后续统一失效。

### 10. 图表（JFreeChart）只统一了字体，没统一配色

- `VisualizationPanel.java:99-105` 只设了 extra/large/regular/small 四个字体；
- `IncomeGapPanel.java:384-410` 手工设了图表与绘图区背景为 `CARD_BG`，但**坐标轴颜色、网格线颜色、序列配色仍是 JFreeChart 默认**。
- 结果：图表是全局最"不像本产品"的元素——默认灰黑轴线与页签的 Ant 蓝灰体系不搭。

### 11. 卡片描边实现方式带来的边缘风险

`RoundedLineBorder.java:40-51` 通过"把圆角外的四个直角填成父容器背景色"来伪造圆角。父容器若是透明叠加或滚动视口，`effectiveBackground()`（L63-68）取到的最远 opaque 祖先可能与实际可见底色不一致，四角会出现浅色小方块。这是一个**潜在**视觉瑕疵，不是必然出现（读代码推断）。

### 12. 做得对、不应改的地方（避免把有意设计当缺陷）

- **行高 26–30 而非 36–40**（`UIConstants.java:194-207` 按字体度量计算）：这是为信息密度做的正确取舍，不要为了"现代"拉高。
- **表格无竖线、斑马纹极淡（#FCFCFC）**：密集数字阅读时降噪，保留。
- **卡片无阴影**：几十张卡片同时存在时，阴影会显著增加视觉噪声与重绘成本，保留。
- **页签下划线 + 选中蓝、左侧人员列表浅蓝选中 + 3px 指示条 + hover**：已经是飞书/Ant 风格的正确实现（`UnderlineTabbedPaneUI`、`BankFlowUI.java:798-830`）。
- **图标 16px / 1.5px 描边统一**（`AppIcons.java:23-24`）：全工程最一致的一块。

---

## 三、Swing 能做到什么程度（诚实判断）

| 能力 | 现状 | 可行性 | 代价 / 风险 |
|---|---|---|---|
| 现代 L&F | 已用 FlatLaf 3.4.1 | 已完成 | 无 |
| 统一字体与字号阶 | 已有令牌，覆盖不全 | 低 | 低：改调用点 |
| 表格行高/斑马纹/选中态 | 已有渲染器，但 5+ 套实现 | 低 | 低：合并为 1 个 `TableStyler` |
| 表头统一渲染 | 部分有、部分没有 | 低 | 低：全局 `TableHeader` 渲染器 |
| 行 hover 高亮 | 列表有，表格无 | 低-中 | 每表加鼠标监听；大表需按"仅在可见区重绘"处理，否则滚动会掉帧 |
| 自定义页签/滚动条/按钮 | 已自绘 | 已完成 | 无 |
| 真圆角卡片（内容裁剪） | 只有描边圆角 | 中 | 需自绘背景 + 裁剪；与既有 `BorderLayout` 内边距约定冲突，易出现内容贴边 |
| 真阴影 | 无（令牌空置） | 中-高 | 需父容器预留外边距，否则被 `JViewport`/`JSplitPane` 裁剪；滚动时重绘成本高 |
| 页面级过渡动画 | 无 | 不建议 | 与"反复核对、快速切换"的效率诉求冲突 |
| 深色模式 | 无 | 不建议本轮做 | 96 个令牌全部缺暗色维度，改造面远大于收益 |

结论：**"现代感"里 80% 的部分 Swing 已经拿到了，剩下 20%（阴影/裁剪/动画）成本高、收益低，且与本工具的高密度定位相冲突。** 值得投入的是"一致性"和"可读性"，不是"更炫"。

---

## 四、三套方案对比

| 维度 | **A 层：收口统一**（推荐先做） | **B 层：补齐底子能力** | **C 层：局部自绘** |
|---|---|---|---|
| 具体动作 | 合并两套表格入口；统一 12pt 正文 / 36 表头 / 单斑马纹 / 单内边距；风险色对比度修订；语义色收敛；HTML 内联色替换 | 全局表头渲染器 + 行 hover + 数字列右对齐 + 排序能力统一 + JFreeChart 主题对齐令牌 | 概览首屏与左侧栏做真阴影/更明显表面分层/圆角裁剪 |
| 视觉收益 | 中高（一致性是"专业感"的主要来源） | 高（表格从"能用"到"专业"） | 中（局部惊艳，整体不变） |
| 改动面 | 10–14 个文件，约 300–500 行，几乎都是样式调用点 | 15–20 个文件，约 800–1200 行 | 3–5 个文件，约 400–800 行，含布局 |
| 风险 | 低（不改布局、不改数据流） | 中（渲染器替换需逐页签回归，注意自定义单元格渲染器被覆盖） | 高（裁剪/重绘/布局挤压，最易引入"改了大收益小"） |
| 回退难度 | 单文件级回滚 | 按类回滚，需保留旧 renderer | 需布局回归，回退成本最高 |
| 适合阶段 | **现在** | A 稳定 1–2 周后 | 仅在 A/B 完成后，挑 1 个页面试点 |

---

## 五、设计令牌草案（可直接用于判断取舍）

### 5.1 色彩

| 角色 | 建议值 | 说明 |
|---|---|---|
| `BG_PAGE` | `#F3F4F6` | 比现 `#F5F5F5` 略冷，与白卡片分层更清楚 |
| `BG_SURFACE` | `#FFFFFF` | 卡片/表格 |
| `BG_SUBTLE` | `#FAFBFC` | 表头、筛选条（替代现 `SECTION_BG`） |
| `BG_HOVER` | `#F5F8FC` | 行/项悬停 |
| `BORDER` | `#E4E7EC` | 卡片、控件描边 |
| `BORDER_SUBTLE` | `#F0F1F3` | 表格横线、分割线 |
| `TEXT_1` | `#1F2329` | 主文字 |
| `TEXT_2` | `#5A6472` | 次要文字 |
| `TEXT_3` | `#8A919E` | 辅助/占位（白底约 4.7:1） |
| `TEXT_DISABLED` | `#B8BEC7` | 禁用 |
| `PRIMARY` | `#1677FF` | 保留（页签/图标已统一） |
| `PRIMARY_HOVER` | `#4096FF` | 保留 |
| `PRIMARY_ACTIVE` | `#0958D9` | 保留 |
| `PRIMARY_BG` | `#E8F2FF` | 选中/浅底（替代 `#E6F4FF`，与主色同系） |
| `PRIMARY_BORDER` | `#91CAFF` | 保留 |
| `SUCCESS_FG` / `BG` | `#1E8E3E` / `#EAF6EC` | 文字用深绿（≈4.6:1） |
| `WARNING_FG` / `BG` | `#B76E00` / `#FFF6E5` | 文字用深橙（≈4.4:1） |
| `DANGER_FG` / `BG` | `#C62828` / `#FDECEA` | 文字用深红（≈5.5:1） |
| `INFO_FG` / `BG` | `#1677FF` / `#E8F2FF` | 复用品牌蓝 |

**原则**：现用的 `#67C23A / #E6A23C / #F56C6C` 只保留为**色块/描边/图标**色，不再作为正文字色。

### 5.2 风险四档（从 6 个红收敛为 4 组）

| 等级 | 文字 | 底色 |
|---|---|---|
| 无 / 低 | `#667085` | `#F2F4F7` |
| 中 | `#B7791F` | `#FFF8E1` |
| 高 | `#C2410C` | `#FFF1E8` |
| 极高 | `#B42318` | `#FDECEA` |

建议删除 `RISK_SEVERE_FG/BG`、`RISK_ORANGE` 这类"介于两档之间"的中间值——它们正是"看不清等级"的来源。

### 5.3 金额方向

| 角色 | 值 |
|---|---|
| 流入 | `#1E7B34` |
| 流出 | `#C62828` |
| 现金 | 保留现紫 `#722ED1` |

### 5.4 字号阶（收敛为 6 档，单位 pt）

| 档位 | 值 | 用途 |
|---|---|---|
| CAPTION | 11 | 辅助说明、状态文案 |
| TABLE | 12 | 表格正文、表头 |
| BODY | 13 | 常规文字、表单 |
| SECTION | 14 bold | 卡片/区块标题 |
| PAGE | 18 bold | 页面标题 |
| KPI | 22 bold | 概览大数字 |

现 `TITLE 16` / `VALUE_SM 20` / `DISPLAY 28` 建议映射进 14 / 18 / 22，去掉"差 2pt 的伪层级"。
字族保持：微软雅黑 → Microsoft YaHei UI → SimHei → PingFang SC（现有回退顺序是对的）。

### 5.5 间距阶

`4 / 8 / 12 / 16 / 24 / 32`（现有 20、28 归并到 16、24）。
现状缺 12 这一档，导致大量 `12/14/10` 的手写边距；补 12 后可以吃掉一批硬编码。

### 5.6 表格

| 项 | 值 |
|---|---|
| 行高 | **30**（维持现状，不放大） |
| 表头高 | **36**（唯一值，令牌化） |
| 单元格左右内边距 | **12** |
| 斑马纹 | `#FAFBFC`（单值） |
| 悬停行 | `#F5F8FC` |
| 选中行 | `#E8F2FF` + 文字 `#1F2329` |
| 网格 | 仅横向 1px `#F0F1F3`，无竖线 |
| 数字列 | 右对齐；金额列建议等宽数字字形，便于纵向比对 |

### 5.7 圆角与描边

| 元素 | 圆角 | 描边 |
|---|---|---|
| 输入框 / 按钮 / 筛选条 | 4 | 1px `#E4E7EC` |
| 统计卡 / 信息卡 / 面板卡片 | 8 | 1px `#F0F1F3` |
| 弹窗 | 10 | 无（FlatLaf 窗口装饰） |
| 表格 / 列表容器 | 0（直角） | 1px `#F0F1F3` |

保留现有约定"整宽容器不套圆角"，但把 `RADIUS_SM=6` 降到 4 会更贴近 Ant/飞书控件观感。

---

## 六、建议的推进顺序（每阶段单独提交，逐阶段验证）

| 阶段 | 内容 | 文件量 | 验收点 |
|---|---|---|---|
| **P0-A1 表格收口** | 只保留一个表格样式入口（建议 `TableStyler`），统一正文 12pt、表头 36、斑马纹、内边距 12、选中/悬停；删除重复的本地 `styleTable` | 10–14 | 4 个顶层页签 + 各子页签逐页对照截图 |
| **P0-A2 可读性** | 风险四档、金额方向、状态色改成"深字浅底"；只改常量值，不改结构 | 1–3 | 12px 下逐档确认可辨；投屏 100% 缩放检查 |
| **P1-A3 令牌回收** | 语义色收敛（红 7→2、橙 3→2、绿 3→2）；删除 0 使用的 `SHADOW_COLOR/RADIUS_XS/RADIUS_XL` | 2–4 | 全局搜索无残留直接色值 |
| **P1-A4 内联色替换** | `TabUIHelper` / `FundFlowTrackingPanel` / `FamilyAssetTab` / `ResumeTimelineTab` / `RelationshipAnalysisPanel` 的 HTML 色改令牌 | 5 | 详情弹窗、空态逐页检查 |
| **P2-B1 表格能力** | 全局表头渲染器、行 hover、数字列右对齐、排序能力统一 | 15–20 | 大表（2 万行）滚动帧率不低于现状 |
| **P2-B2 图表对齐** | JFreeChart 统一轴/网格/序列色到令牌 | 2–3 | 折线图、饼图与页面灰阶一致 |
| **P3-C 局部自绘** | 仅"综合概览"首屏 + 左侧栏做阴影/表面分层试点 | 3–5 | 与其余页签无割裂；不引入滚动卡顿 |

如果只做一件事：**P0-A1 + P0-A2**。这两步不碰布局，却能同时解决"不一致"和"看不清风险"两个最实际的问题。

---

## 七、场景适配提醒（办案工具不是官网）

1. **不要为了"现代"拉大行高**：现 30px 已接近密度上限，36–40px 会让一屏少看 30% 记录。改造时守死"行高不变"。
2. **不要降低对比度来"柔和"**：长时间盯屏最容易疲劳的是低对比度灰字。正文/风险文字应按上面 4.5:1 下限约束。
3. **风险识别优先级高于品牌表达**：四档风险必须在色相 + 明度上都可分；不要出现"中风险橙"和"高相似橙"两个相近值。
4. **投屏 / 打印**：浅底浅字在投影仪上会直接消失；打印时建议表格恢复竖线、去掉极淡斑马纹（导出层单独处理，不反向影响屏幕）。
5. **高频切换页面**：不要加页面切换动画；下划线页签 + 无动画的即时切换是对的。
6. **多窗口核对**：弹窗统一走 `DialogStyle`，避免出现各弹窗标题栏/按钮样式不一（`UIComponents.showConfirm/showInfo` 已统一，但 `BankFlowUI.java:150` 仍有裸 `JOptionPane`）。

---

## 八、说明：哪些是确认的，哪些是推断的

**读代码确认：**
- FlatLaf 3.4.1 已接入、入口与回退逻辑；
- 96 个颜色常量、85 处 `new Color`、13 个字体常量；
- 两套表格入口及其 12/13pt 差异、实际调用位置；
- 表头 32/36/默认三档、斑马纹两值、网格线三种做法；
- 风险色被用作正文的具体位置；
- `SHADOW_COLOR / RADIUS_XS / RADIUS_XL` 零使用；
- HTML 内联色位置；
- JFreeChart 只设字体未设配色；
- 页签/滚动条/按钮/图标/弹窗已自绘完成。

**基于经验的推断：**
- 对比度数值（按 WCAG 相对亮度公式估算，非实测仪器值，误差约 ±0.1）；
- "12 vs 13pt 混合可被感知"以及视觉收益幅度（30–40%）是经验估计；
- 改动行数量级与文件数是规模估算，不是逐行清点；
- `RoundedLineBorder` 四角露底是潜在风险，取决于父容器结构，未逐一实证；
- 方案 B/C 的性能影响为经验判断，尚未做基准测试。

---

## 附：本轮未做的事

- 未修改任何源码、未新增依赖、未提交、未做视觉回归截图。
- 建议落地时按用户既有约定：**先列待改文件清单确认 → 每个阶段单独提交**。
