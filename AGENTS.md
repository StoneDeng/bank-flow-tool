# 项目 UI 规则

以下为硬性规则，新增/修改界面时必须遵守：

1. **禁止自造字体与颜色**
   - 禁止 `new Font(...)`、`Font.deriveFont(...)`、`new Color(...)`。
   - 禁止写死字号、字重、颜色值。
   - 必须使用 `com.bankflow.ui.UIConstants` 中的字体令牌（如 `SUBTITLE_FONT`、`BODY_BOLD_FONT`、`CAPTION_FONT`、`DISPLAY_FONT`）和颜色令牌（如 `TEXT_PRIMARY`、`TEXT_SECONDARY`、`CARD_BG`、`PAGE_BG`、`RISK_*`）。

2. **优先复用现有组件**
   - 新卡片必须优先复用现有卡片创建入口（如 `OverviewTab.createModernCard()`、`createCardHeader()`）或既有卡片/表格组件。
   - 卡片标题必须与现有风险卡片保持同一装饰条、字体、间距和左对齐规范。
   - 标签列、值列统一左对齐，禁止数字居中，禁止用 `GridLayout` 把内容拉满整行造成大片空白。

3. **新建组件必须说明理由**
   - 确需新建面板/卡片组件时，必须在提交说明或代码注释中写明：为什么现有组件不能满足、复用了哪些令牌与布局规范。
   - 不允许以“新页面”为由另起一套视觉样式。

4. **布局验收**
   - 桌面 1440×900 下页面应完整可见；三段式布局必须三段等高。
   - 长文本区域必须限高（截断或内部滚动），不得撑高整页。
