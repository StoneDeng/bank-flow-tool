# A 层落地报告（A1 表格收口 + A2 风险色）

> 本轮只做 A 层。未 commit、未 push、未新增依赖、未改布局/数据流/交互。
> 基线：`mvn -o compile` exit 0；`mvn -o test` 141 个测试全过。

---

## 一、结论

- **改动 15 个文件，+53 / −94 行**（其中 14 个源码文件 + 1 个既有 `.gitignore` 改动不属于本轮，见文末）。
- **A1 的实现方式**：`UIComponents.styleTable` 成为唯一实现，`TabUIHelper.styleDataTable` 改为**一行委托**。理由：`ui.theme` 本来就是设计系统层，表头渲染器、斑马纹、选中态、边框都已在这里；委托后 12 个调用点无需改动，改动面最小，且以后只可能改一处。没有选择"两边各改一遍数值"，因为那只是把分叉推迟。
- **观感上最大的变化**：汇总流水表、关联人/资金爆发/地址碰撞等页签的**正文从 13pt 统一到 12pt**；表头从 32/36/默认三档统一到 **36**；卡片内手写表头（Affiliation）从"13pt 常规灰字"变成"12pt 加粗深字"；所有表体单元格统一 **12px 左右内边距**。整体会比改动前更"收紧、齐整"，信息密度不降。
- **A2 的结果**：危险红 7 个值收敛到 1 个 `#C62828`；风险四档文字全部改为深色，白底/浅底组合下最低 **4.56:1**、最高 **5.62:1**，全部 ≥ AA 4.5:1。

---

## 二、改动文件清单与逐处对照

### 2.1 `UIConstants.java`（令牌层）

| 位置 | 旧值 | 新值 | 说明 |
|---|---|---|---|
| `SUCCESS_COLOR` | `#67C23A`（103,194,58） | `#2E7D32`（46,125,50） | 成功绿文字；白底 2.24 → 5.13 |
| `WARNING_COLOR` | `#E6A23C`（230,162,60） | `#A16207`（161,98,7） | 警告橙文字；白底 2.19 → 4.92 |
| `DANGER_COLOR` | `#F56C6C`（245,108,108） | `#C62828`（198,40,40） | **危险红唯一值**；白底 2.9 → 5.62 |
| `DANGER_HOVER` | `#FF7875`（255,120,117） | `#B42318`（180,35,24） | 深色底上的悬停态，改为再压深 |
| `RISK_MID_FG` | `#B7791F`（183,121,31） | `= WARNING_COLOR` `#A16207` | 中风险文字，收敛到警告橙色阶 |
| `RISK_HIGH_FG` | `#D84814`（216,74,20） | `#C2410C`（194,65,12） | 高风险文字；浅橙底 3.89 → 4.66 |
| `RISK_SEVERE_FG` | `#C62828` | `= DANGER_COLOR` `#C62828` | 视觉不变，改为别名 |
| `MONEY_IN_FG` | `#2E7D32` | `= SUCCESS_COLOR` `#2E7D32` | 视觉不变，改为别名 |
| `MONEY_OUT_FG` | `#C62828` | `= DANGER_COLOR` `#C62828` | 视觉不变，改为别名 |
| `PROFILE_RED_FG` | `#D32F2F`（211,47,47） | `= DANGER_COLOR` `#C62828` | 收敛到唯一危险红 |
| `PROFILE_GREEN_FG` | `#388E3C`（56,142,60） | `= SUCCESS_COLOR` `#2E7D32` | 收敛到唯一成功绿 |
| `WARNING_DARK` | `#B45309`（180,83,9） | `= WARNING_COLOR` `#A16207` | 收敛到唯一警告橙 |
| `DETAIL_DANGER_FG` | `#D4380D`（212,56,13） | `= DANGER_COLOR` `#C62828` | 收敛到唯一危险红 |
| `TABLE_HEADER_HEIGHT` | `computeRowHeight(SMALL_BOLD_FONT,18)`（约 34，随 DPI/字体漂移） | **`36`** | 全工程唯一、确定的表头高度 |

> 危险红收敛结果：`DANGER_COLOR / RISK_SEVERE_FG / MONEY_OUT_FG / PROFILE_RED_FG / DETAIL_DANGER_FG` 现在都指向 `#C62828` 一个值；`RISK_HIGH_FG #C2410C` 属于"高风险等级"色阶而非 danger 语义，单独保留（否则高风险与极高风险会变成同色）。

### 2.2 表格样式（A1）

| 文件 | 旧 | 新 |
|---|---|---|
| `theme/UIComponents.java` | `RiskRowRenderer` 内边距 `5,10,5,10` | `5,12,5,12` |
| `visualization/TabUIHelper.java`（`styleDataTable`） | 正文 `LABEL_FONT` **13pt**；手写表头/网格/间距 | **一行委托** `UIComponents.styleTable(table)`（12pt / 36 表头 / 斑马纹 / 12px） |
| `visualization/TabUIHelper.java`（`createStyledTable`） | 正文 `LABEL_FONT` 13pt；表头 `BODY_BOLD_FONT` 13pt 粗体；无表头高度 | 正文 `SMALL_FONT` **12pt**；表头 `SMALL_FONT` 12pt 粗体；表头高度 **36**（保留"无网格"，见 2.5） |
| `SummaryFlowPanel.java` | 正文 `LABEL_FONT` 13pt；手写表头（12pt/36/横线）；单元格无内边距 | 调用 `UIComponents.styleTable` 后仍保留 `AUTO_RESIZE_OFF` 与排序器；`applySummaryRowStyle` 增加 `EmptyBorder(0,12,0,12)` |
| `visualization/AffiliationPanel.java` | 表头 `LABEL_FONT` **13pt 常规**、`#595959`、高度默认；斑马纹 `#FAFAFA`；内边距 10 | 委托统一入口：表头 **12pt 粗体 `#1F2329`、36 高**；斑马纹 `#FCFCFC`；内边距 **12** |
| `visualization/RelatedPartyPanel.java` | 表头高度硬编码 **36**；斑马纹 `#FAFAFA`；内边距 10 | 委托统一入口；高度走令牌 36；斑马纹 `#FCFCFC`；内边距 **12** |
| `visualization/FundBurstPanel.java` | 私有 `styleTable` 手写整套；斑马纹 `#FAFAFA`；内边距 10 | 私有方法改为调用统一入口 + 保留自定义 `PeriodRenderer`；斑马纹 `#FCFCFC`；内边距 **12** |
| `visualization/TimeCollisionPanel.java` | 表头 **32**（2 张表） | `UIConstants.TABLE_HEADER_HEIGHT`（**36**） |
| `visualization/TellerCollisionTab.java` | 内边距 `5,10`（2 个渲染器） | `5,12` |
| `visualization/RelationshipAnalysisPanel.java` | 内边距 `5,10` | `5,12` |
| `visualization/FundFlowTrackingPanel.java` | 内边距 `5,10` | `5,12` |
| `visualization/AddressCollisionTab.java` | 自定义渲染器无内边距（2 处） | 增加 `EmptyBorder(0,12,0,12)` |
| `visualization/RelatedPersonAnalysisTab.java` | 自定义渲染器无内边距 | 增加 `EmptyBorder(0,12,0,12)` |
| `visualization/PersonCrossDialog.java` | 正文 `LABEL_FONT` 13pt（注释写明"对齐汇总流水表"） | 正文 `SMALL_FONT` **12pt**（继续与汇总表对齐，见 2.5） |

---

## 三、A2 对比度实测（WCAG 相对亮度公式，精确到 0.01）

### 3.1 风险四档文字

| 等级 | 旧文字色 | 旧对比度 | 新文字色 | 新底色 | 新对比度 | 达标 |
|---|---|---|---|---|---|---|
| 低 | `#67C23A` | 2.24:1 | `#2E7D32` | `#EEF2F6` | **4.56:1** | ✔ |
| 中 | `#B7791F` | 3.43:1（浅橙底） | `#A16207` | `#FFF8E1` | **4.63:1** | ✔ |
| 高 | `#D84814` | 3.89:1（浅橙底） | `#C2410C` | `#FFF0E8` | **4.66:1** | ✔ |
| 极高 | `#C62828` | 4.92:1 | `#C62828` | `#FDECEC` | **4.92:1** | ✔ |

### 3.2 其它受影响的状态文字（白底）

| 用途 | 旧值 | 旧对比度 | 新值 | 新对比度 | 达标 |
|---|---|---|---|---|---|
| 成功/流入 | `#67C23A` | 2.24:1 | `#2E7D32` | **5.13:1** | ✔ |
| 警告/中风险 | `#E6A23C` | 2.19:1 | `#A16207` | **4.92:1** | ✔ |
| 危险/流出/极高 | `#F56C6C` | 2.90:1 | `#C62828` | **5.62:1** | ✔ |
| 高风险 | `#D84814` | 4.32:1 | `#C2410C` | **5.18:1** | ✔ |
| 角色红 | `#D32F2F` | 4.98:1 | `#C62828` | 5.62:1 | ✔（且已收敛） |
| 角色绿 | `#388E3C` | 4.35:1 | `#2E7D32` | 5.13:1 | ✔（且已收敛） |
| 详情风险 | `#D4380D` | 4.80:1 | `#C62828` | 5.62:1 | ✔（且已收敛） |

结论：**所有风险等级文字及其浅底组合均 ≥ 4.5:1**；最低的是低风险 `4.56:1`，仍达标。

---

## 四、斑马纹与表头高度的最终选值及理由

### 斑马纹：`#FCFCFC`（`TABLE_ROW_ALT_BG`）

没有选 `#FAFAFA`，理由三条：

1. `#FAFAFA` 是 `SECTION_BG`，同时被表头、区块底色、筛选条复用。用它做斑马纹会让"表头 / 区块 / 条纹"三层变成同一个灰，层次反而更平。
2. `#FCFCFC` 比 `#FAFAFA` 亮 2 个灰阶，更接近白，符合用户明确要求的"斑马纹保持极淡、不要加深成明显条纹"。
3. 它本来就是 `UIComponents.ZebraCellRenderer` 使用的专用斑马纹令牌，选它是收敛到既有语义，而不是新造值。

### 表头高度：`36`

- 用户指定统一到 36；旧值 `computeRowHeight(SMALL_BOLD_FONT, 18)` 会随系统 DPI 与字体度量漂移（约 34–36），同一份代码在不同机器上表头不一样高。
- 改成字面量 36 后跨机器确定；`TimeCollisionPanel` 的 32 和 `RelatedPartyPanel` 的 36 都归到这个令牌。
- 行高仍为 30，没有跟着放大。

---

## 五、刻意没改的地方

### 5.1 用户明确要求保留的 5 条

1. **行高 30**：未动 `TABLE_ROW_HEIGHT`，也没有任何表把它调大。
2. **表格不画竖线**：统一入口仍是 `showVerticalLines=false`。
3. **斑马纹极淡**：只统一到 `#FCFCFC`，没有加深。
4. **卡片不加阴影**：未动 `card()` / `RoundedLineBorder`，`SHADOW_COLOR` 仍保持未启用。
5. **页签下划线、列表 hover**：`UnderlineTabbedPaneUI` 与左侧人员列表渲染代码一行未改。

### 5.2 判断为"有意设计"而保留的

- **`TabUIHelper.createStyledTable` 保持无网格 + 无斑马纹**：它只服务 `FamilyAssetTab` 的卡片内嵌小表，本来就不是滚动数据表；这里只把 13pt 字号和表头对齐到 12/36，不强行加网格线。
- **`TimeCollisionPanel` 保留 `setShowGrid(false)` 与 8px 单元格内边距**：它是卡片内的紧凑碰撞表，无网格是刻意的降噪设计；只把表头高度从 32 归到 36。
- **`AccountProfilePanel` / `CollisionAnalysisTab` 的点列表**：它们用的是 `JList` 而不是 `JTable`，其 `SECTION_BG` 交替色属于列表语义，未按表格斑马纹处理。
- **`PersonCrossDialog` 的 13pt 有明确注释**（"对齐汇总流水表样式"），这是本轮唯一遇到"有理由的 13pt"。它的理由是**与汇总表一致**，而不是 13pt 本身更易读；汇总表按 A1 统一到 12pt 后，弹窗跟着改成 12pt 才继续满足这个理由，因此一并调整并在此报备。

### 5.3 明确留在 A 层之外的残留（未改）

- **HTML 内联色**：`TabUIHelper:311/318`、`FundFlowTrackingPanel:380-396`、`FamilyAssetTab:320`、`ResumeTimelineTab:1374-1381`、`RelationshipAnalysisPanel:349-387` 全部未动。
- **仍是浅色文字的橙系语义色**：`PROFILE_ORANGE_FG #FA8C16`（白底 2.38:1）、`TAG_ORANGE_FG #E65100`（3.79:1）、`RISK_ORANGE #FF783F`（2.62:1）。它们分别用于角色、标签、星级强度，不属于风险等级文字，按"A 层不扩散"保留；如果下一轮要做全站可读性，这三个是首要候选。
- **`getRiskLevelColor` / `getSeverityColor`**：仍把"高"映射到 `RISK_ORANGE`，但全工程没有调用点（死代码），未动；若将来启用需先改成 `RISK_HIGH_FG`。
- **其它未使用令牌**（`SHADOW_COLOR`、`RADIUS_XS/XL`）属于 A3 回收范围，本轮未删。

---

## 六、验证结果

| 命令 | 结果 |
|---|---|
| `mvn -o -q compile` | **exit 0**，无编译错误 |
| `mvn -o test` | **141 个测试全部通过**，BUILD SUCCESS |

说明：
- 测试运行过程中 Maven 提示 `application.properties` 被移动又恢复（工程内测试的既有行为）；检查后文件仍在（3573 字节），内容未被本轮修改。
- `git status` 里的 `.gitignore` 有 3 行"本地文档不入库"的改动，是**本轮之前就存在**的，我没有改动它。
- 未执行 `git commit` / `git push`。

---

## 七、启动后自检建议（最能看出差别的页面）

1. **银行流水分析 → 汇总流水表**（改动最集中）：正文应是 12pt，表头 36 高，单元格左右各 12px，行高仍是 30。
2. **可视化 → 人员关联分析**：左"关联人"表与右"交易对手"表应同为 12pt、同表头高度、同斑马纹；原先 13pt 的大表应明显收紧。
3. **可视化 → 资金爆发 / 时间碰撞**：同一屏内左右表头应一样高（36），碰撞表头不再比其他表矮。
4. **风险颜色**：综合概览的危险数字、时间碰撞的"风险等级"列、流水表的红/橙/绿文字，应从浅色变成深字；浅底红/橙/绿块应仍然柔和。
5. **人员交叉核对弹窗**：表格文字变 12pt，应与汇总流水表观感一致。
