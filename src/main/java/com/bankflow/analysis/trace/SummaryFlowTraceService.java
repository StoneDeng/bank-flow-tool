package com.bankflow.analysis.trace;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 汇总流水资金追踪服务。
 * <p>
 * 把原 {@code SummaryFlowPanel} 里的匹配索引、候选筛选、金额守恒与理财累计匹配等 13 个私有方法
 * 整体搬到分析层，全部按 {@link TraceColumns} 的原始列索引读取 {@code deduplicatedData}；
 * 界面只保留后台任务、数据版本校验与路径展示。逻辑与文案未做任何重写。
 */
public class SummaryFlowTraceService {

    private static final Pattern WS_PATTERN = Pattern.compile("\\s+");
    private static final Pattern PRODUCT_CODE_PATTERN = Pattern.compile("[A-Za-z0-9]{4,}");
    /** 曾用账号多值分隔 */
    private static final Pattern PREV_ACCT_SPLIT_PATTERN = Pattern.compile("[,，]");
    /** 产品代码须含至少一个数字 */
    private static final Pattern DIGIT_PATTERN = Pattern.compile("\\d");

    /** 原始数据（第 0 行是表头），行号与界面模型行号差 1 */
    private final List<List<String>> data;
    private final TraceColumns columns;

    /** 匹配索引随服务实例缓存：同一批数据多次追踪只建一次 */
    private TraceIndex traceIndex;

    public SummaryFlowTraceService(List<List<String>> data, TraceColumns columns) {
        this.data = data;
        this.columns = columns;
    }

    /**
     * 从指定行开始追踪资金路径。
     *
     * @return 追踪结果；索引构建被取消（线程中断）时返回 null
     */
    public TraceResult trace(int startRow, String direction) {
        if (data == null || data.size() <= 1 || columns == null) {
            return new TraceResult(new LinkedHashSet<Integer>(), false, 0, new HashSet<Integer>());
        }
        if (traceIndex == null) {
            traceIndex = buildTraceIndex();
            if (traceIndex == null) return null; // 已被取消
        }
        Run run = new Run(startRow, direction);
        run.findNextTraceSteps(startRow);
        return new TraceResult(run.pathRows, run.hasLoop, run.lastStepCandidateCount,
                run.previousAccountMatchedRows);
    }

    /** 资金追踪匹配索引：账号（账号/卡号/曾用账号列）与姓名的归一化值 → 行号列表 */
    private static class TraceIndex {
        Map<String, List<Integer>> byAccount = new HashMap<>();     // 账号列 + 本方卡号列
        Map<String, List<Integer>> byPrevAccount = new HashMap<>(); // 曾用账号列（拆分后逐个登记）
        Map<String, List<Integer>> byName = new HashMap<>();        // 归一化姓名
    }

    /**
     * 一遍全表扫描建立追踪匹配索引（后台线程执行）。
     * 后续每一步只需查表取候选，避免 20 步 × 94 万行的重复全表扫描。
     */
    private TraceIndex buildTraceIndex() {
        TraceIndex idx = new TraceIndex();
        int rows = rowCount();
        for (int r = 0; r < rows; r++) {
            if ((r & 0x1FFF) == 0 && Thread.currentThread().isInterrupted()) return null; // 响应取消
            String acct = WS_PATTERN.matcher(getCellValue(r, columns.account)).replaceAll("");
            if (!acct.isEmpty()) idx.byAccount.computeIfAbsent(acct, k -> new ArrayList<>()).add(r);
            String card = WS_PATTERN.matcher(getCellValue(r, columns.card)).replaceAll("");
            if (!card.isEmpty() && !card.equals(acct)) idx.byAccount.computeIfAbsent(card, k -> new ArrayList<>()).add(r);
            String name = normalizeName(getCellValue(r, columns.name));
            if (!name.isEmpty()) idx.byName.computeIfAbsent(name, k -> new ArrayList<>()).add(r);
            // 曾用账号列被隐藏，从原始数据读取（与 matchesAccount 口径一致）
            if (columns.previousAccount >= 0 && data != null && r + 1 < data.size()) {
                List<String> origRow = data.get(r + 1);
                if (origRow != null && columns.previousAccount < origRow.size()) {
                    String prevAccValue = origRow.get(columns.previousAccount);
                    if (prevAccValue != null && !prevAccValue.trim().isEmpty()) {
                        for (String prevAcc : PREV_ACCT_SPLIT_PATTERN.split(prevAccValue.trim())) {
                            String trimmed = WS_PATTERN.matcher(prevAcc.trim()).replaceAll("");
                            if (!trimmed.isEmpty()) idx.byPrevAccount.computeIfAbsent(trimmed, k -> new ArrayList<>()).add(r);
                        }
                    }
                }
            }
        }
        return idx;
    }

    /** 单次追踪的中间状态，替代原页签上的 tracePathRows/traceDirection 等实例字段 */
    private final class Run {
        final int startRow;
        final String direction;
        final boolean forward;
        final Set<Integer> pathRows = new LinkedHashSet<>();
        final Set<Integer> previousAccountMatchedRows = new HashSet<>();
        boolean hasLoop;
        int lastStepCandidateCount;

        Run(int startRow, String direction) {
            this.startRow = startRow;
            this.direction = direction;
            this.forward = "forward".equals(direction);
            this.pathRows.add(startRow);
        }

        /** 按目标账号从索引收集候选行：账号/卡号命中 + 曾用账号命中（后者标记⚠账号变更提示） */
        private List<Integer> accountCandidates(String targetAcct) {
            List<Integer> result = new ArrayList<>();
            if (targetAcct == null || targetAcct.isEmpty() || traceIndex == null) return result;
            String normalizedTarget = WS_PATTERN.matcher(targetAcct).replaceAll("");
            Set<Integer> seen = new HashSet<>();
            List<Integer> main = traceIndex.byAccount.get(normalizedTarget);
            if (main != null) {
                for (int r : main) if (seen.add(r)) result.add(r);
            }
            List<Integer> prev = traceIndex.byPrevAccount.get(normalizedTarget);
            if (prev != null) {
                for (int r : prev) {
                    if (seen.add(r)) {
                        result.add(r);
                        previousAccountMatchedRows.add(r); // 通过曾用账号匹配到：界面显示账号变更提示
                    }
                }
            }
            return result;
        }

        /** 按归一化姓名从索引取候选行 */
        private List<Integer> nameCandidates(String normalizedName) {
            if (traceIndex == null || normalizedName == null || normalizedName.isEmpty()) return Collections.emptyList();
            List<Integer> list = traceIndex.byName.get(normalizedName);
            return list != null ? list : Collections.emptyList();
        }

        /**
         * 查找下一步交易并自动连入路径，递归追踪直到无法继续
         * 两级匹配：Level1 按账号（方向分支） → Level2 理财产品匹配（交易摘要产品账号）
         * 每级匹配后取时间最近的一笔，自动加入路径并继续追踪
         */
        private void findNextTraceSteps(int fromModelRow) {
            if (fromModelRow < 0 || fromModelRow >= rowCount()) return;

            // 防止无限递归（最多追踪20步）
            if (pathRows.size() > 20) return;

            String name = getCellValue(fromModelRow, columns.name);
            String ownAcct = WS_PATTERN.matcher(getCellValue(fromModelRow, columns.account)).replaceAll("");
            String cpAcct = WS_PATTERN.matcher(getCellValue(fromModelRow, columns.counterpartyAccount)).replaceAll("");
            String timeStr = getCellValue(fromModelRow, columns.time);
            String tradeSummary = getCellValue(fromModelRow, columns.tradeSummary);
            String tradeType = getCellValue(fromModelRow, columns.tradeType);
            String debitCredit = getCellValue(fromModelRow, columns.debitCredit);
            String cpName = columns.counterpartyName >= 0 ? getCellValue(fromModelRow, columns.counterpartyName) : "";
            boolean isForward = forward;

            int nextRow = -1;

            // Level 1: 按账号匹配（根据交易方向+追踪方向决定查找主体和目标方向）
            // 账号匹配同时检查"账号"列和"本方卡号"列，解决不同银行字段不一致问题
            // 对方账号为空时回退到按对方名称匹配，本人账号为空时回退到按本人名称匹配
            if ("出".equals(debitCredit)) {
                // 出账交易：本人把钱付给对方
                if (isForward) {
                    // 正向：钱到了对方，找对方账号的后续出账（资金继续流出）
                    if (!cpAcct.isEmpty()) {
                        nextRow = findBestMatch(fromModelRow, timeStr, isForward,
                            accountCandidates(cpAcct),
                            r -> "出".equals(getCellValue(r, columns.debitCredit)));
                    } else if (!cpName.isEmpty()) {
                        // 对方账号为空时，按对方名称匹配后续出账（索引已按归一化姓名命中）
                        nextRow = findBestMatch(fromModelRow, timeStr, isForward,
                            nameCandidates(normalizeName(cpName)),
                            r -> "出".equals(getCellValue(r, columns.debitCredit)));
                    }
                } else {
                    // 反向：这笔支出的钱从哪来？找本人账号的前序进账
                    if (!ownAcct.isEmpty()) {
                        nextRow = findBestMatch(fromModelRow, timeStr, isForward,
                            accountCandidates(ownAcct),
                            r -> "进".equals(getCellValue(r, columns.debitCredit)));
                    } else if (!name.isEmpty()) {
                        // 本人账号为空时，按本人名称匹配前序进账
                        nextRow = findBestMatch(fromModelRow, timeStr, isForward,
                            nameCandidates(normalizeName(name)),
                            r -> "进".equals(getCellValue(r, columns.debitCredit)));
                    }
                }
            } else {
                // 进账交易 → 钱到了本人账户
                if (isForward) {
                    // 正向：找本人账号的后续出账（钱到了我这，看我怎么花的）
                    if (!ownAcct.isEmpty()) {
                        nextRow = findBestMatch(fromModelRow, timeStr, isForward,
                            accountCandidates(ownAcct),
                            r -> "出".equals(getCellValue(r, columns.debitCredit)));
                    } else if (!name.isEmpty()) {
                        // 本人账号为空时，按本人名称匹配后续出账
                        nextRow = findBestMatch(fromModelRow, timeStr, isForward,
                            nameCandidates(normalizeName(name)),
                            r -> "出".equals(getCellValue(r, columns.debitCredit)));
                    }
                } else {
                    // 反向：对方给我的钱从哪来？找对方账号的前序进账
                    if (!cpAcct.isEmpty()) {
                        nextRow = findBestMatch(fromModelRow, timeStr, isForward,
                            accountCandidates(cpAcct),
                            r -> "进".equals(getCellValue(r, columns.debitCredit)));
                    } else if (!cpName.isEmpty()) {
                        // 对方账号为空时，按对方名称匹配前序进账
                        nextRow = findBestMatch(fromModelRow, timeStr, isForward,
                            nameCandidates(normalizeName(cpName)),
                            r -> "进".equals(getCellValue(r, columns.debitCredit)));
                    }
                }
            }

            // Level 2: 理财产品匹配——仅在 Level 1 因对方（基金公司）无流水落空时触发
            // 出账正向（买理财，钱付给基金公司）→ 找本人后续进账（赎回，钱回来）
            // 进账反向（赎回，追溯对应买入）→ 找本人前序出账（买理财）
            // 其他两个分支（出账反向、进账正向）Level 1 已覆盖，不触发 Level 2
            // 注意：理财买入/赎回金额天然不等（有收益/亏损），不走20%容差，只校验守恒比例（30%-200%）
            if (nextRow < 0) {
                // 从交易摘要和对方名称中提取产品代码（取最长的）
                String productCode = extractProductCode(tradeSummary);
                String cpProductCode = extractProductCode(cpName);
                if (cpProductCode.length() > productCode.length()) productCode = cpProductCode;
                if (!productCode.isEmpty() && !ownAcct.isEmpty()) {
                    final String targetDirection;
                    if (isForward && "出".equals(debitCredit)) {
                        targetDirection = "进"; // 买理财→找赎回进账
                    } else if (!isForward && "进".equals(debitCredit)) {
                        targetDirection = "出"; // 赎回→追溯买入出账
                    } else {
                        targetDirection = null; // 其他场景 Level 1 已覆盖
                    }
                    if (targetDirection != null) {
                        final String fd = targetDirection;
                        // 收集候选：同名+同账号+方向匹配+摘要或对方名称含产品代码+时间窗口
                        // 姓名经索引命中（归一化口径，与 Level 1 名称回退一致），不再全表扫描
                        List<Integer> wmCandidates = new ArrayList<>();
                        for (int r : nameCandidates(normalizeName(name))) {
                            if (r == fromModelRow || pathRows.contains(r)) continue;
                            if (!matchesAccount(r, ownAcct)) continue;
                            if (!fd.equals(getCellValue(r, columns.debitCredit))) continue;
                            String rSummary = getCellValue(r, columns.tradeSummary);
                            String rCpName = columns.counterpartyName >= 0 ? getCellValue(r, columns.counterpartyName) : "";
                            if (!rSummary.contains(productCode) && !rCpName.contains(productCode)) continue;
                            String rTime = getCellValue(r, columns.time);
                            if (rTime.isEmpty()) continue;
                            // 理财时间窗口放宽到365天（持有期可达数月/数年），方向必须正确
                            int cmp = rTime.compareTo(timeStr);
                            if (isForward && cmp <= 0) continue;  // 正向：必须晚于
                            if (!isForward && cmp >= 0) continue;  // 反向：必须早于
                            long days = daysBetweenTimeStr(timeStr, rTime);
                            if (days < 0 || days > 365) continue;
                            wmCandidates.add(r);
                        }
                        lastStepCandidateCount = Math.max(lastStepCandidateCount, wmCandidates.size());
                        if (!wmCandidates.isEmpty()) {
                            double currentAmount = parseAmountDouble(getCellValue(fromModelRow, columns.amount));
                            if (!Double.isNaN(currentAmount) && currentAmount != 0) {
                                // 尝试累计匹配：按时间排序后累加，直到累计金额接近目标金额
                                List<Integer> cumulativeMatches = findCumulativeWealthMatches(wmCandidates, currentAmount, timeStr, isForward);
                                if (!cumulativeMatches.isEmpty()) {
                                    // 累计匹配成功：将所有匹配行加入路径并递归追踪
                                    for (int matchedRow : cumulativeMatches) {
                                        if (!pathRows.contains(matchedRow)) {
                                            pathRows.add(matchedRow);
                                            findNextTraceSteps(matchedRow);
                                        }
                                    }
                                    return; // 累计匹配已处理，直接返回
                                }
                            }
                            // 累计匹配失败，回退到单笔匹配（时间优先）
                            int wmBest = -1;
                            double wmBestDiff = Double.MAX_VALUE;
                            String wmBestTime = null;
                            for (int r : wmCandidates) {
                                double amt = parseAmountDouble(getCellValue(r, columns.amount));
                                if (Double.isNaN(amt) || Double.isNaN(currentAmount) || currentAmount == 0) {
                                    String rTime = getCellValue(r, columns.time);
                                    if (wmBest < 0 || isTimeCloser(rTime, wmBestTime, timeStr, isForward)) {
                                        wmBest = r;
                                        wmBestTime = rTime;
                                    }
                                    continue;
                                }
                                double ratio = Math.abs(amt) / Math.abs(currentAmount);
                                if (ratio < 0.1 || ratio > 5.0) continue; // 放宽到10%，支持累计场景的单笔
                                double diff = Math.abs(Math.abs(amt) - Math.abs(currentAmount));
                                String rTime = getCellValue(r, columns.time);
                                if (wmBestTime == null
                                        || isTimeCloser(rTime, wmBestTime, timeStr, isForward)
                                        || (rTime.equals(wmBestTime) && diff < wmBestDiff)) {
                                    wmBestDiff = diff;
                                    wmBest = r;
                                    wmBestTime = rTime;
                                }
                            }
                            nextRow = wmBest;
                        }
                    }
                }
            }

            // 找到下一步 → 循环检测 → 加入路径 → 递归继续追踪
            if (nextRow >= 0) {
                // 循环检测：检查下一步的对方账号是否等于起始账号（资金回流到起点=真循环）
                // 不是同账号重复出现——同一个人的连续交易账号必然相同，那不是循环
                if (startRow >= 0) {
                    String startCpAcct = WS_PATTERN.matcher(getCellValue(startRow, columns.counterpartyAccount)).replaceAll("");
                    String nextCpAcct = WS_PATTERN.matcher(getCellValue(nextRow, columns.counterpartyAccount)).replaceAll("");
                    if (!startCpAcct.isEmpty() && !nextCpAcct.isEmpty() && startCpAcct.equals(nextCpAcct)) {
                        hasLoop = true;
                    }
                }
                pathRows.add(nextRow);
                findNextTraceSteps(nextRow);
            }
        }

        /**
         * 检查指定行的账号是否匹配目标账号（同时检查"账号"列、"本方卡号"列和"曾用账号"列）
         * 通过曾用账号匹配时，会记录到 previousAccountMatchedRows 用于UI显示账号变更提示
         * 注意：曾用账号列被隐藏，不在表格模型中，需从 deduplicatedData 直接读取
         */
        private boolean matchesAccount(int row, String targetAcct) {
            if (targetAcct == null || targetAcct.isEmpty()) return false;
            String normalizedTarget = WS_PATTERN.matcher(targetAcct).replaceAll("");
            // 检查账号列
            if (columns.account >= 0) {
                String acctValue = WS_PATTERN.matcher(getCellValue(row, columns.account)).replaceAll("");
                if (acctValue.equals(normalizedTarget)) return true;
            }
            // 检查本方卡号列
            if (columns.card >= 0) {
                String cardValue = WS_PATTERN.matcher(getCellValue(row, columns.card)).replaceAll("");
                if (cardValue.equals(normalizedTarget)) return true;
            }
            // 检查曾用账号列（该列被隐藏，从原始数据读取）
            if (columns.previousAccount >= 0 && data != null) {
                // 表格模型行号 = 原始数据行号 - 1（第0行是表头）
                int origRowIdx = row + 1;
                if (origRowIdx < data.size()) {
                    List<String> origRow = data.get(origRowIdx);
                    if (origRow != null && columns.previousAccount < origRow.size()) {
                        String prevAccValue = origRow.get(columns.previousAccount);
                        if (prevAccValue != null && !prevAccValue.trim().isEmpty()) {
                            for (String prevAcc : PREV_ACCT_SPLIT_PATTERN.split(prevAccValue)) {
                                String trimmed = WS_PATTERN.matcher(prevAcc.trim()).replaceAll("");
                                if (trimmed.equals(normalizedTarget)) {
                                    previousAccountMatchedRows.add(row);
                                    return true;
                                }
                            }
                        }
                    }
                }
            }
            return false;
        }

        /**
         * 查找最佳匹配行：优先金额匹配（20%容差），金额相同时取时间最近
         * 金额守恒约束：候选金额必须在当前金额的30%-200%之间，防止串到零碎小额或天价无关交易
         * 容差内无匹配→终止追踪（返回-1），不再"取金额最接近"的无关交易
         * @param accountHits 索引预筛出的账号/姓名命中行（调用方负责账号或姓名维度的匹配）
         */
        private int findBestMatch(int fromRow, String currentTime, boolean isForward,
                                  List<Integer> accountHits, Predicate<Integer> condition) {
            // 阶段1：在索引候选中收集满足方向/时间条件的行（不再全表扫描）
            List<Integer> candidates = new ArrayList<>();
            for (int r : accountHits) {
                if (r == fromRow || pathRows.contains(r)) continue;
                if (!condition.test(r)) continue;
                String rTime = getCellValue(r, columns.time);
                if (rTime.isEmpty() || !isTimeMatch(rTime, currentTime, isForward)) continue;
                candidates.add(r);
            }
            lastStepCandidateCount = candidates.size();
            if (candidates.isEmpty()) return -1;

            // 获取当前交易金额
            String currentAmtStr = getCellValue(fromRow, columns.amount);
            double currentAmount = parseAmountDouble(currentAmtStr);
            boolean hasAmount = !Double.isNaN(currentAmount) && currentAmount != 0
                    && columns.amount >= 0;

            if (!hasAmount) {
                // 无金额信息，回退到纯时间匹配
                return selectByTime(candidates, currentTime, isForward);
            }

            double tolerance = Math.abs(currentAmount) * 0.5; // 50%容差，允许凑钱支出（账户原有余额+新进账一起花）

            // 阶段2：在容差范围内且满足金额守恒（30%-200%）的候选中，优先取时间最近的，时间相同取金额最接近
            int bestInTolerance = -1;
            double bestInToleranceDiff = Double.MAX_VALUE;
            String bestInToleranceTime = null;
            for (int r : candidates) {
                double amt = parseAmountDouble(getCellValue(r, columns.amount));
                if (Double.isNaN(amt)) continue;
                double absAmt = Math.abs(amt);
                // 金额守恒约束：下游金额应在当前金额的30%-200%之间
                double ratio = absAmt / Math.abs(currentAmount);
                if (ratio < 0.3 || ratio > 2.0) continue;
                double diff = Math.abs(absAmt - Math.abs(currentAmount));
                if (diff <= tolerance) {
                    String rTime = getCellValue(r, columns.time);
                    // 优先时间最近，时间相同再比金额差
                    if (bestInToleranceTime == null
                            || isTimeCloser(rTime, bestInToleranceTime, currentTime, isForward)
                            || (rTime.equals(bestInToleranceTime) && diff < bestInToleranceDiff)) {
                        bestInToleranceDiff = diff;
                        bestInTolerance = r;
                        bestInToleranceTime = rTime;
                    }
                }
            }
            // 容差内有匹配 → 返回最佳候选
            if (bestInTolerance >= 0) return bestInTolerance;
            // 容差内无匹配 → 回退到时间优先匹配（账号和方向已匹配，仅金额不连续，保留路径供人工排查）
            return selectByTime(candidates, currentTime, isForward);
        }

        /** 纯时间匹配：正向取最小（最近的未来），反向取最大（最近的过去） */
        private int selectByTime(List<Integer> candidates, String currentTime, boolean isForward) {
            int bestRow = -1;
            String bestTime = null;
            for (int r : candidates) {
                String rTime = getCellValue(r, columns.time);
                if (bestTime == null || (isForward ? rTime.compareTo(bestTime) < 0 : rTime.compareTo(bestTime) > 0)) {
                    bestTime = rTime;
                    bestRow = r;
                }
            }
            return bestRow;
        }

        /** 判断 candidateTime 是否比 currentBestTime 更接近 currentTime（正向取更小，反向取更大） */
        private boolean isTimeCloser(String candidateTime, String currentBestTime, String currentTime, boolean isForward) {
            if (currentBestTime == null) return true;
            if (candidateTime == null) return false;
            return isForward ? candidateTime.compareTo(currentBestTime) < 0 : candidateTime.compareTo(currentBestTime) > 0;
        }

        /**
         * 累计理财匹配：将候选交易按时间从近到远累加，当累计金额接近目标金额时，返回整批交易。
         * 用于“多次申购累计赎回”或“多次赎回累计申购”场景。
         * 匹配成功条件：累计金额 / 目标金额 在 0.8~1.2 之间。
         */
        private List<Integer> findCumulativeWealthMatches(List<Integer> candidates, double targetAmount, String currentTime, boolean isForward) {
            List<Integer> result = new ArrayList<>();
            if (candidates.isEmpty() || Double.isNaN(targetAmount) || targetAmount == 0) return result;

            // 按时间从近到远排序
            List<Integer> sorted = new ArrayList<>(candidates);
            sorted.sort((a, b) -> {
                String ta = getCellValue(a, columns.time);
                String tb = getCellValue(b, columns.time);
                int cmp = ta.compareTo(tb);
                return isForward ? cmp : -cmp;
            });

            double absTarget = Math.abs(targetAmount);
            double accumulated = 0;

            for (int r : sorted) {
                double amt = parseAmountDouble(getCellValue(r, columns.amount));
                if (Double.isNaN(amt)) continue;
                accumulated += Math.abs(amt);
                result.add(r);

                double ratio = accumulated / absTarget;
                // 累计金额达到目标80%~120%范围，匹配成功
                if (ratio >= 0.8 && ratio <= 1.2) {
                    return result;
                }
                // 累计金额已超过目标120%，继续加也没用
                if (ratio > 1.2) {
                    result.clear();
                    return result;
                }
            }

            // 全部候选用完仍未达到80%，匹配失败
            result.clear();
            return result;
        }
    }

    /** 从文本中提取产品代码：匹配所有4位以上的字母数字组合，取最长的（必须包含至少一个数字）
     *  支持 "JX072018QYHY03Y99产品实时赎回户"、"ZH072011001000Y01产品实时申购户" 等格式 */
    private static String extractProductCode(String summary) {
        if (summary == null || summary.isEmpty()) return "";
        Matcher m = PRODUCT_CODE_PATTERN.matcher(summary);
        String longest = "";
        while (m.find()) {
            String token = m.group();
            // 产品代码必须包含至少一个数字（排除纯文字如"理财产品赎回"）
            if (!DIGIT_PATTERN.matcher(token).find()) continue;
            if (token.length() > longest.length()) longest = token;
        }
        return longest;
    }

    /** 判断时间是否匹配（正向：candidate严格晚于current且在30天内；反向：candidate严格早于current且在30天内）
     *  空时间不匹配——时间未知的行不应被串联 */
    private static boolean isTimeMatch(String candidateTime, String currentTime, boolean isForward) {
        if (candidateTime == null || currentTime == null || candidateTime.isEmpty() || currentTime.isEmpty()) return false;
        int cmp = candidateTime.compareTo(currentTime);
        if (isForward) {
            if (cmp <= 0) return false; // 正向必须严格晚于
        } else {
            if (cmp >= 0) return false; // 反向必须严格早于
        }
        // 30天时间窗口，防止跨数月/数年的无关交易被串入
        long days = daysBetweenTimeStr(currentTime, candidateTime);
        return days >= 0 && days <= 30;
    }

    /** 计算两个时间字符串之间的天数差（绝对值），解析失败返回-1 */
    private static long daysBetweenTimeStr(String earlier, String later) {
        LocalDateTime d1 = parseTimeStr(earlier);
        LocalDateTime d2 = parseTimeStr(later);
        if (d1 == null || d2 == null) return -1;
        return Math.abs(Duration.between(d1, d2).toDays());
    }

    /** 解析时间字符串，支持 "yyyy-MM-dd HH:mm:ss"、"yyyy/MM/dd HH:mm"、"yyyy-MM-dd" 等格式 */
    private static LocalDateTime parseTimeStr(String s) {
        if (s == null || s.trim().isEmpty()) return null;
        s = s.trim().replace('/', '-');
        try {
            if (s.length() >= 19) return LocalDateTime.parse(s.substring(0, 19), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            if (s.length() >= 16) return LocalDateTime.parse(s.substring(0, 16), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
            if (s.length() >= 10) return LocalDate.parse(s.substring(0, 10)).atStartOfDay();
        } catch (Exception e) { /* fallthrough */ }
        return null;
    }

    /** 归一化姓名用于匹配：去除NBSP(\u00a0)、全角空格(\u3000)和所有空白字符 */
    private static String normalizeName(String name) {
        if (name == null) return "";
        return WS_PATTERN.matcher(name.replace('\u00a0', ' ').replace('\u3000', ' ')).replaceAll("");
    }

    /**
     * 解析金额字符串为double（支持含逗号、万、亿等格式）
     */
    private static double parseAmountDouble(String s) {
        if (s == null || s.trim().isEmpty()) return Double.NaN;
        String t = s.trim().replace(",", "").replace("，", "");
        try {
            if (t.contains("万")) {
                return Double.parseDouble(t.replace("万", "")) * 10000;
            }
            if (t.contains("亿")) {
                return Double.parseDouble(t.replace("亿", "")) * 100000000;
            }
            return Double.parseDouble(t);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    /** 模型行数（原始数据去掉表头） */
    private int rowCount() {
        return data == null ? 0 : Math.max(0, data.size() - 1);
    }

    /** 按原始列索引读取单元格值；越界或空值统一返回空串 */
    private String getCellValue(int modelRow, int colIndex) {
        if (modelRow < 0 || colIndex < 0 || data == null) return "";
        int dataRow = modelRow + 1;
        if (dataRow < 0 || dataRow >= data.size()) return "";
        List<String> row = data.get(dataRow);
        if (row == null || colIndex >= row.size()) return "";
        String value = row.get(colIndex);
        return value != null ? value.trim() : "";
    }
}
