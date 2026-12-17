package com.bankflow.io;

import com.bankflow.exception.ExcelReadException;
import com.bankflow.util.BankFlowLogger;
import com.bankflow.util.CellValueExtractor;
import com.bankflow.config.ConfigUtils;
import com.bankflow.util.DateTimeParser;
import com.bankflow.util.HeaderResolver;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.model.SharedStrings;
import org.apache.poi.xssf.model.StylesTable;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.XMLReaderFactory;

import java.io.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

public class ExcelReaderImpl {

    /** 文件级读取进度回调：(已完成文件数, 总文件数)，由后台线程调用 */
    private volatile java.util.function.BiConsumer<Integer, Integer> fileProgressListener;

    /** 注册文件级读取进度回调（仅目录多文件读取时触发，单文件读取不触发） */
    public void setFileProgressListener(java.util.function.BiConsumer<Integer, Integer> listener) {
        this.fileProgressListener = listener;
    }

    private void notifyFileProgress(int done, int total) {
        java.util.function.BiConsumer<Integer, Integer> l = fileProgressListener;
        if (l != null) {
            try {
                l.accept(done, total);
            } catch (Exception ignore) {
                // 回调异常不影响读取
            }
        }
    }
    private static final String TRANSACTION_TIME_COL = "交易时间";
    private static final List<String> SUPPORTED_EXCEL_TYPES = Arrays.asList("xlsx", "xls");
    
    private static final BankFlowLogger logger = BankFlowLogger.getLogger(ExcelReaderImpl.class);
    
    private List<String> configTargetHeaders;
    private boolean fastReadMode = true;
    private boolean verboseLogging = true;
    private boolean parallelMode = true;
    private ExecutorService executorService;
    private int parallelWorkerCount;
    /** 全局在途任务许可：多个批次/目录并发调用 readFilesInParallel 时共享同一个池，必须统一限流 */
    private final Semaphore submissionPermits;
    
    private final CellValueExtractor cellExtractor;
    private final DateTimeParser dateTimeParser;
    private final HeaderResolver headerResolver;

    public ExcelReaderImpl() {
        this.configTargetHeaders = ConfigUtils.getTargetHeaders();
        this.cellExtractor = new CellValueExtractor();
        this.dateTimeParser = new DateTimeParser(logger.asConsumer());
        this.headerResolver = new HeaderResolver(cellExtractor, logger.asConsumer());
        this.parallelWorkerCount = Math.min(Runtime.getRuntime().availableProcessors(), 4);
        int queueCapacity = parallelWorkerCount * 2;
        this.executorService = new ThreadPoolExecutor(
                parallelWorkerCount, parallelWorkerCount, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                // 兜底：极端并发下由调用线程执行，避免直接抛 RejectedExecutionException
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
        this.submissionPermits = new Semaphore(parallelWorkerCount + queueCapacity);
        logger.info("初始化完成，配置表头：" + (configTargetHeaders == null ? "无" : configTargetHeaders));
        logger.info("并行处理模式：" + (parallelMode ? "开启" : "关闭") + "，线程数：" + parallelWorkerCount);
    }

    public void setFastReadMode(boolean fastReadMode) {
        this.fastReadMode = fastReadMode;
        logger.info("快速读取模式：" + (fastReadMode ? "开启" : "关闭"));
    }

    public void setVerboseLogging(boolean verboseLogging) {
        this.verboseLogging = verboseLogging;
    }

    /** 文件级读取后处理器：参数为(文件, 该文件解析出的数据，含表头行)，用于调用方做按文件回填等处理 */
    private java.util.function.BiConsumer<File, List<List<String>>> filePostProcessor;

    public void setFilePostProcessor(java.util.function.BiConsumer<File, List<List<String>>> processor) {
        this.filePostProcessor = processor;
    }

    public void setParallelMode(boolean parallelMode) {
        this.parallelMode = parallelMode;
        logger.info("并行文件处理模式：" + (parallelMode ? "开启" : "关闭"));
    }

    public void shutdown() {
        if (executorService != null) {
            executorService.shutdown();
            try {
                if (!executorService.awaitTermination(5, TimeUnit.SECONDS)) {
                    executorService.shutdownNow();
                }
            } catch (InterruptedException e) {
                executorService.shutdownNow();
            }
        }
    }

    public List<List<String>> readSingleFile(String excelPath, List<String> customCols) {
        logger.debug("读取单个文件：" + excelPath);
        List<String> targetHeaders = getFinalTargetHeaders(customCols);
        if (targetHeaders == null || targetHeaders.isEmpty()) {
            throw ExcelReadException.unsupportedFormat(excelPath, "未配置表头且未传入自定义列名");
        }
        if (!new File(excelPath).exists()) {
            throw ExcelReadException.fileNotFound(excelPath);
        }
        return readSingleExcel(excelPath, targetHeaders);
    }

    public List<List<String>> readWithNameAndTimeFilter(String inputPath, List<String> customCols,
                                                       String nameHeader, List<String> selectedNames,
                                                       LocalDateTime startTime, LocalDateTime endTime) {
        logger.debug("按名称+时间段筛选读取：" + inputPath
                + "，选中名称数：" + selectedNames.size()
                + "，时间范围：" + (startTime == null ? "无" : startTime.format(DateTimeFormatter.ofPattern("yyyy-MM-dd")))
                + " 至 " + (endTime == null ? "无" : endTime.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))));

        List<String> targetHeaders = getFinalTargetHeaders(customCols);
        if (targetHeaders == null || targetHeaders.isEmpty()) {
            throw new ExcelReadException("未配置表头且未传入自定义列名", inputPath, null, "参数校验");
        }
        if (!targetHeaders.contains(nameHeader)) {
            throw new ExcelReadException("目标表头不含名称列：" + nameHeader, inputPath, null, "列校验");
        }
        if (!targetHeaders.contains(TRANSACTION_TIME_COL)) {
            throw new ExcelReadException("目标表头不含交易时间列：" + TRANSACTION_TIME_COL + "，无法进行时间段筛选", 
                inputPath, null, "列校验");
        }

        File inputFile = new File(inputPath);
        List<List<String>> allData = new ArrayList<>();
        if (inputFile.isDirectory()) {
            allData = readDirectoryWithNameAndTimeFilter(inputFile, targetHeaders, nameHeader, selectedNames, startTime, endTime);
        } else if (isExcelFile(inputFile)) {
            allData = readSingleExcelWithNameAndTimeFilter(inputFile.getAbsolutePath(), targetHeaders, nameHeader, selectedNames, startTime, endTime);
        } else {
            throw ExcelReadException.unsupportedFormat(inputPath, "非文件或目录");
        }

        sortDataByTime(allData, targetHeaders.indexOf(TRANSACTION_TIME_COL));
        logger.debug("名称+时间段筛选读取完成，总数据行数：" + allData.size());
        return allData;
    }

    /**
     * 全列读取 - 读取Excel所有列（不按target.headers过滤）
     * 用于汇总流水导出，保留源Excel的完整列结构
     */
    public List<List<String>> readAllColumns(String inputPath) {
        logger.debug("全列读取开始：" + inputPath);
        List<String> targetHeaders = getFinalTargetHeaders(null);
        if (targetHeaders == null || targetHeaders.isEmpty()) {
            throw new ExcelReadException("未配置表头，无法定位表头行", inputPath, null, "参数校验");
        }

        File inputFile = new File(inputPath);
        List<List<String>> allData;
        if (inputFile.isDirectory()) {
            allData = readAllColumnsDirectory(inputFile, targetHeaders);
        } else if (isExcelFile(inputFile)) {
            allData = readAllColumnsSingleFile(inputFile.getAbsolutePath(), targetHeaders);
        } else {
            throw ExcelReadException.unsupportedFormat(inputPath, "非文件或目录");
        }

        if (targetHeaders.contains(TRANSACTION_TIME_COL)) {
            // 在全列数据中查找交易时间列的索引
            List<String> headerRow = allData.get(0);
            int timeColIndex = headerRow.indexOf(TRANSACTION_TIME_COL);
            if (timeColIndex >= 0) {
                sortDataByTime(allData, timeColIndex);
            }
        }

        logger.debug("全列读取完成，总数据行数：" + allData.size());
        return allData;
    }

    private List<List<String>> readAllColumnsSingleFile(String excelPath, List<String> targetHeaders) {
        String fileType = excelPath.substring(excelPath.lastIndexOf(".") + 1).toLowerCase();
        if ("xlsx".equals(fileType) && fastReadMode) {
            return readXlsxAllColumnsEventReader(excelPath, targetHeaders);
        } else if ("xlsx".equals(fileType) || "xls".equals(fileType)) {
            return readAllColumnsUserModel(excelPath, targetHeaders);
        } else {
            throw new ExcelReadException("不支持的文件格式：" + fileType, excelPath, null, "格式校验");
        }
    }

    private List<List<String>> readAllColumnsDirectory(File dir, List<String> targetHeaders) {
        File[] excelFiles = collectExcelFilesRecursively(dir);
        if (excelFiles == null || excelFiles.length == 0) {
            throw new ExcelReadException("目录（含子目录）下无Excel文件", dir.getAbsolutePath(), null, "目录扫描");
        }
        List<List<String>> allData = new ArrayList<>();
        List<String> baseHeaders = null;
        for (File file : excelFiles) {
            List<List<String>> fileData = readAllColumnsSingleFile(file.getAbsolutePath(), targetHeaders);
            if (fileData == null || fileData.isEmpty()) {
                continue;
            }
            List<String> fileHeader = fileData.get(0);
            if (baseHeaders == null) {
                // 以首个文件表头为基准
                baseHeaders = fileHeader;
                allData.add(fileHeader);
                for (int i = 1; i < fileData.size(); i++) {
                    allData.add(fileData.get(i));
                }
                continue;
            }
            // 按表头名对齐：建立该文件列名→下标映射，缺失列填空，避免列结构不同导致错列
            Map<String, Integer> colIndexMap = new HashMap<>();
            for (int i = 0; i < fileHeader.size(); i++) {
                String headerName = fileHeader.get(i);
                if (headerName != null && !headerName.trim().isEmpty() && !colIndexMap.containsKey(headerName)) {
                    colIndexMap.put(headerName, i);
                }
            }
            for (int i = 1; i < fileData.size(); i++) {
                List<String> srcRow = fileData.get(i);
                List<String> alignedRow = new ArrayList<>(Collections.nCopies(baseHeaders.size(), ""));
                for (int c = 0; c < baseHeaders.size(); c++) {
                    Integer srcIndex = colIndexMap.get(baseHeaders.get(c));
                    if (srcIndex != null && srcIndex < srcRow.size()) {
                        alignedRow.set(c, srcRow.get(srcIndex));
                    }
                }
                allData.add(alignedRow);
            }
        }
        return allData;
    }

    /**
     * 以只读方式打开 OOXML 包。
     * <p>
     * 两个约束必须同时满足，所以只能用 {@code OPCPackage.open(File, PackageAccess.READ)}：
     * <p>
     * 1) 不能省略 PackageAccess：默认的 {@code OPCPackage.open(File)} 以 READ_WRITE 打开，关闭时会回写
     * 源文件、把 xlsx 的 lastModified 刷成当前时间。解析缓存依赖源文件快照（名+大小+mtime）判断有效性，
     * 一旦读文件就改 mtime，缓存会被自己反复判失效，导致每次加载都重新解析。显式传 READ 后实测读取
     * 前后 mtime 完全一致。
     * <p>
     * 2) 不能用 {@code OPCPackage.open(InputStream)}：该方式（ZipInputStreamZipEntrySource）会把 zip
     * 中每个条目整体解压进内存，单条目上限 100,000,000 字节（ZipArchiveFakeEntry.DEFAULT_MAX_ENTRY_SIZE）。
     * 单个 sheet 解压后超过 100MB 的大流水文件（如华夏 254MB、浦发 229MB、柯莱特-工行 112MB）会直接抛
     * "Tried to read data but the maximum length for this record type is 100,000,000"。按 File 打开走
     * ZipFileZipEntrySource，条目按流读取，不受该上限约束、内存占用也更低。
     */
    private static OPCPackage openPackageReadOnly(String excelPath) throws Exception {
        return OPCPackage.open(new File(excelPath), PackageAccess.READ);
    }

    private List<List<String>> readXlsxAllColumnsEventReader(String excelPath, List<String> targetHeaders) {
        try (OPCPackage pkg = openPackageReadOnly(excelPath)) {
            XSSFReader reader = new XSSFReader(pkg);
            SharedStrings sharedStrings = reader.getSharedStringsTable();
            StylesTable stylesTable = reader.getStylesTable();

            XMLReader parser = XMLReaderFactory.createXMLReader();

            // 遍历所有sheet读取，避免多sheet文件数据丢失；以首个非空sheet表头为准
            List<String> headerRow = null;
            List<List<String>> allDataRows = new ArrayList<>();
            Iterator<InputStream> sheets = reader.getSheetsData();
            while (sheets.hasNext()) {
                InputStream sheetStream = sheets.next();
                InputSource sheetSource = new InputSource(sheetStream);

                ExcelSheetHandlers.AllColumnsSheetHandler handler =
                    new ExcelSheetHandlers.AllColumnsSheetHandler(sharedStrings, stylesTable, targetHeaders);
                parser.setContentHandler(handler);
                parser.parse(sheetSource);
                sheetStream.close();

                List<String> sheetHeader = handler.getHeaderRow();
                if (sheetHeader == null) {
                    // 跳过空sheet（未识别到表头行）
                    continue;
                }
                if (headerRow == null) {
                    headerRow = new ArrayList<>(sheetHeader);
                    // 去除尾部空列
                    while (!headerRow.isEmpty() && headerRow.get(headerRow.size() - 1).trim().isEmpty()) {
                        headerRow.remove(headerRow.size() - 1);
                    }
                }
                // 数据行裁剪到表头列数
                for (List<String> dataRow : handler.getDataRows()) {
                    while (dataRow.size() > headerRow.size()) {
                        dataRow.remove(dataRow.size() - 1);
                    }
                    allDataRows.add(dataRow);
                }
            }

            if (headerRow == null) {
                throw ExcelReadException.headerNotFound(excelPath);
            }

            List<List<String>> fileData = new ArrayList<>();
            fileData.add(headerRow);
            fileData.addAll(allDataRows);

            logger.debug("全列读取完成（快速模式）：" + excelPath + "，数据行数：" + allDataRows.size());
            return fileData;

        } catch (Exception e) {
            throw ExcelReadException.ioError(excelPath, e);
        }
    }

    private List<List<String>> readAllColumnsUserModel(String excelPath, List<String> targetHeaders) {
        FileInputStream fis = null;
        Workbook workbook = null;
        try {
            fis = new FileInputStream(excelPath);
            workbook = WorkbookFactory.create(fis);

            // 遍历所有sheet读取，避免多sheet文件数据丢失；以首个非空sheet表头为准
            List<String> allHeaders = null;
            List<List<String>> fileData = new ArrayList<>();

            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);

                int headerRowIndex = headerResolver.findHeaderRow(sheet, targetHeaders);
                if (headerRowIndex == -1) {
                    // 跳过空sheet（未识别到表头行）
                    continue;
                }

                Row headerRow = sheet.getRow(headerRowIndex);
                if (allHeaders == null) {
                    allHeaders = new ArrayList<>();
                    int maxCols = headerRow.getLastCellNum();
                    for (int i = 0; i < maxCols; i++) {
                        Cell cell = headerRow.getCell(i);
                        allHeaders.add(cell != null ? cellExtractor.getCleanValue(cell) : "");
                    }
                    // 去除尾部空列
                    while (!allHeaders.isEmpty() && allHeaders.get(allHeaders.size() - 1).trim().isEmpty()) {
                        allHeaders.remove(allHeaders.size() - 1);
                    }
                    fileData.add(allHeaders);
                }

                for (int i = headerRowIndex + 1; i <= sheet.getLastRowNum(); i++) {
                    Row row = sheet.getRow(i);
                    if (row == null) continue;

                    List<String> rowData = new ArrayList<>();
                    boolean hasData = false;
                    for (int j = 0; j < allHeaders.size(); j++) {
                        Cell cell = row.getCell(j);
                        String headerName = j < allHeaders.size() ? allHeaders.get(j) : "";
                        String cellValue;
                        if (cellExtractor.isNoScientificField(headerName)) {
                            cellValue = cellExtractor.getNonScientificValue(cell, workbook);
                        } else {
                            cellValue = cellExtractor.getCleanValue(cell);
                        }
                        rowData.add(cellValue);
                        if (cellValue != null && !cellValue.trim().isEmpty()) {
                            hasData = true;
                        }
                    }
                    if (hasData) {
                        fileData.add(rowData);
                    }
                }
            }

            if (allHeaders == null) {
                throw ExcelReadException.headerNotFound(excelPath);
            }

            logger.debug("全列读取完成（用户模型）：" + excelPath + "，数据行数：" + (fileData.size() - 1));
            return fileData;

        } catch (Exception e) {
            throw ExcelReadException.ioError(excelPath, e);
        } finally {
            try {
                if (workbook != null) workbook.close();
                if (fis != null) fis.close();
            } catch (Exception ignored) {}
        }
    }

    public List<List<String>> readWithNameFilter(String inputPath, List<String> customCols, String nameHeader, List<String> selectedNames) {
        return readWithNameAndTimeFilter(inputPath, customCols, nameHeader, selectedNames, null, null);
    }

    public List<List<String>> read(String inputPath, List<String> customCols) {
        logger.debug("开始读取：" + inputPath);
        List<String> targetHeaders = getFinalTargetHeaders(customCols);
        if (targetHeaders == null || targetHeaders.isEmpty()) {
            throw new ExcelReadException("未配置表头且未传入自定义列名，请检查配置文件或UI参数", inputPath, null, "参数校验");
        }
        logger.debug("最终使用的表头：" + targetHeaders);

        File inputFile = new File(inputPath);
        List<List<String>> allData = new ArrayList<>();
        if (inputFile.isDirectory()) {
            allData = readDirectory(inputFile, targetHeaders);
        } else if (isExcelFile(inputFile)) {
            allData = readSingleExcel(inputFile.getAbsolutePath(), targetHeaders);
        } else {
            throw ExcelReadException.unsupportedFormat(inputPath, "非文件或目录");
        }

        if (targetHeaders.contains(TRANSACTION_TIME_COL)) {
            sortDataByTime(allData, targetHeaders.indexOf(TRANSACTION_TIME_COL));
            logger.debug("数据按交易时间排序完成");
        } else {
            logger.debug("表头不含交易时间，跳过排序");
        }

        logger.debug("读取完成，总数据行数：" + allData.size());
        return allData;
    }

    private List<List<String>> readDirectory(File dir, List<String> targetHeaders) {
        File[] excelFiles = collectExcelFilesRecursively(dir);
        if (excelFiles == null || excelFiles.length == 0) {
            throw new ExcelReadException("目录（含子目录）下无Excel文件（.xlsx/.xls）", dir.getAbsolutePath(), null, "目录扫描");
        }
        logger.info("递归扫描目录发现 " + excelFiles.length + " 个Excel文件：" + dir.getAbsolutePath());

        if (parallelMode && excelFiles.length > 1) {
            return readDirectoryParallel(Arrays.asList(excelFiles), targetHeaders);
        }
        
        List<List<String>> allData = new ArrayList<>();
        // 使用配置的目标表头作为输出表头
        if (targetHeaders != null && !targetHeaders.isEmpty()) {
            allData.add(new ArrayList<>(targetHeaders));
        }

        int fileIndex = 0;
        for (File file : excelFiles) {
            try {
                List<List<String>> fileData = readSingleExcel(file.getAbsolutePath(), targetHeaders);
                if (fileData.size() <= 1) {
                    logger.debug("跳过空文件：" + file.getName());
                    continue;
                }
                // 跳过第一个文件的表头（已经使用配置的表头）
                allData.addAll(fileData.subList(1, fileData.size()));
                logger.debug("已读取文件：" + file.getName() + "，累计数据行数：" + (allData.size() - 1));
            } catch (Exception e) {
                logger.warn("读取文件失败，跳过该文件：" + file.getName() + "，原因：" + e.getMessage());
            }
            notifyFileProgress(fileIndex + 1, excelFiles.length);
            fileIndex++;
        }
        return allData;
    }

    private List<List<String>> readDirectoryParallel(List<File> excelFiles, List<String> targetHeaders) {
        logger.info("并行读取目录，文件数：" + excelFiles.size());
        return readFilesInParallel(excelFiles, targetHeaders, "并行读取", index ->
                readSingleExcel(excelFiles.get(index).getAbsolutePath(), targetHeaders));
    }

    private List<List<String>> readFilesInParallel(List<File> excelFiles, List<String> targetHeaders,
                                                   String operation, FileReader reader) {
        List<List<String>> allData = new ArrayList<>();
        if (targetHeaders != null && !targetHeaders.isEmpty()) {
            allData.add(new ArrayList<>(targetHeaders));
        }

        ExecutorCompletionService<IndexedFileResult> completionService =
                new ExecutorCompletionService<>(executorService);
        List<List<List<String>>> orderedResults = new ArrayList<List<List<String>>>(
                Collections.<List<List<String>>>nCopies(excelFiles.size(), null));
        int maxInFlight = parallelWorkerCount * 2;
        int nextSubmit = 0;
        int nextMerge = 0;
        int completed = 0;
        int totalRows = 0;

        while (nextMerge < excelFiles.size()) {
            while (nextSubmit < excelFiles.size() && nextSubmit - nextMerge < maxInFlight) {
                // 多个批次会并发进入本方法并共享同一个线程池：先拿全局在途许可，再提交。
                // 许可数 = 工作线程 + 队列容量，保证不会把队列压满；极端情况下 CallerRunsPolicy 再兜底。
                try {
                    submissionPermits.acquire();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    logger.error(operation + "提交任务被中断：" + e.getMessage());
                    break;
                }
                final int index = nextSubmit++;
                try {
                    completionService.submit(() -> {
                        try {
                            List<List<String>> data;
                            try {
                                data = reader.read(index);
                            } catch (Exception e) {
                                logger.error(operation + "文件失败：" + excelFiles.get(index).getName()
                                        + "，错误：" + e.getMessage());
                                data = new ArrayList<>();
                            }
                            return new IndexedFileResult(index, data);
                        } finally {
                            submissionPermits.release();
                        }
                    });
                } catch (RuntimeException e) {
                    submissionPermits.release();
                    throw e;
                }
            }

            try {
                IndexedFileResult result = completionService.take().get();
                orderedResults.set(result.index, result.data);
                completed++;
                notifyFileProgress(completed, excelFiles.size());

                while (nextMerge < excelFiles.size() && orderedResults.get(nextMerge) != null) {
                    List<List<String>> fileData = orderedResults.get(nextMerge);
                    if (fileData.size() > 1) {
                        allData.addAll(fileData.subList(1, fileData.size()));
                        totalRows += fileData.size() - 1;
                        logger.debug("已读取文件：" + excelFiles.get(nextMerge).getName()
                                + "，新增数据行数：" + (fileData.size() - 1));
                    } else {
                        logger.debug("跳过空文件：" + excelFiles.get(nextMerge).getName());
                    }
                    nextMerge++;
                    orderedResults.set(nextMerge - 1, null);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                logger.error("获取" + operation + "任务结果被中断：" + e.getMessage());
                break;
            } catch (ExecutionException e) {
                throw new RuntimeException("获取" + operation + "任务结果失败", e.getCause());
            }
        }

        logger.info(operation + "完成，总数据行数：" + totalRows);
        return allData;
    }

    @FunctionalInterface
    private interface FileReader {
        List<List<String>> read(int index) throws Exception;
    }

    private static final class IndexedFileResult {
        private final int index;
        private final List<List<String>> data;

        private IndexedFileResult(int index, List<List<String>> data) {
            this.index = index;
            this.data = data;
        }
    }

    private List<List<String>> readDirectoryWithNameAndTimeFilter(File dir, List<String> targetHeaders,
                                                                 String nameHeader, List<String> selectedNames,
                                                                 LocalDateTime startTime, LocalDateTime endTime) {
        File[] excelFiles = collectExcelFilesRecursively(dir);
        if (excelFiles == null || excelFiles.length == 0) {
            throw new ExcelReadException("目录（含子目录）下无Excel文件（.xlsx/.xls）", dir.getAbsolutePath(), null, "目录扫描");
        }

        if (parallelMode && excelFiles.length > 1) {
            return readDirectoryWithNameAndTimeFilterParallel(
                Arrays.asList(excelFiles), targetHeaders, nameHeader, selectedNames, startTime, endTime
            );
        }

        // 使用配置的目标表头作为输出表头
        List<List<String>> allData = new ArrayList<>();
        if (targetHeaders != null && !targetHeaders.isEmpty()) {
            allData.add(new ArrayList<>(targetHeaders));
        }
        
        for (File file : excelFiles) {
            List<List<String>> filteredFileData = readSingleExcelWithNameAndTimeFilter(
                    file.getAbsolutePath(), targetHeaders, nameHeader, selectedNames, startTime, endTime
            );
            if (filteredFileData.size() <= 1) {
                logger.debug("筛选后无数据，跳过文件：" + file.getName());
                continue;
            }
            // 跳过文件表头（已经使用配置的表头）
            allData.addAll(filteredFileData.subList(1, filteredFileData.size()));
            logger.debug("筛选读取文件：" + file.getName() + "，新增数据行数：" + (filteredFileData.size() - 1));
        }

        return allData;
    }

    private List<List<String>> readDirectoryWithNameAndTimeFilterParallel(
            List<File> excelFiles, List<String> targetHeaders,
            String nameHeader, List<String> selectedNames,
            LocalDateTime startTime, LocalDateTime endTime) {
        logger.info("并行筛选读取目录，文件数：" + excelFiles.size());
        return readFilesInParallel(excelFiles, targetHeaders, "并行筛选读取", index ->
                readSingleExcelWithNameAndTimeFilter(
                        excelFiles.get(index).getAbsolutePath(), targetHeaders,
                        nameHeader, selectedNames, startTime, endTime));
    }

    private List<List<String>> readSingleExcel(String excelPath, List<String> targetHeaders) {
        String fileType = excelPath.substring(excelPath.lastIndexOf(".") + 1).toLowerCase();
        List<List<String>> fileData;
        if ("xlsx".equals(fileType) && fastReadMode) {
            fileData = readXlsxWithEventReader(excelPath, targetHeaders);
        } else if ("xlsx".equals(fileType)) {
            fileData = readXlsxWithUserModel(excelPath, targetHeaders);
        } else if ("xls".equals(fileType)) {
            fileData = readXlsWithUserModel(excelPath, targetHeaders);
        } else {
            throw new ExcelReadException("不支持的文件格式：" + fileType, excelPath, null, "格式校验");
        }
        // 应用文件级后处理（如名称回填），对所有读取路径生效
        if (filePostProcessor != null && fileData != null && fileData.size() > 1) {
            try {
                filePostProcessor.accept(new File(excelPath), fileData);
            } catch (Exception e) {
                logger.warn("文件读取后处理失败：" + excelPath + "，原因：" + e.getMessage());
            }
        }
        return fileData;
    }

    private List<List<String>> readSingleExcelWithNameAndTimeFilter(String excelPath, List<String> targetHeaders,
                                                                   String nameHeader, List<String> selectedNames,
                                                                   LocalDateTime startTime, LocalDateTime endTime) {
        String fileType = excelPath.substring(excelPath.lastIndexOf(".") + 1).toLowerCase();
        List<List<String>> fileData = new ArrayList<>();
        fileData.add(targetHeaders);

        if ("xlsx".equals(fileType) && fastReadMode) {
            List<List<String>> filteredRows = readXlsxWithNameAndTimeEventFilter(
                    excelPath, targetHeaders, nameHeader, selectedNames, startTime, endTime
            );
            fileData.addAll(filteredRows);
        } else {
            List<List<String>> fullData = readSingleExcel(excelPath, targetHeaders);
            if (fullData.size() <= 1) {
                return fileData;
            }

            int nameColIndex = targetHeaders.indexOf(nameHeader);
            int timeColIndex = targetHeaders.indexOf(TRANSACTION_TIME_COL);

            for (int i = 1; i < fullData.size(); i++) {
                List<String> row = fullData.get(i);
                boolean nameMatch = row.size() > nameColIndex && selectedNames.contains(row.get(nameColIndex).trim());
                if (!nameMatch) {
                    continue;
                }
                boolean timeMatch = dateTimeParser.isInTimeRange(row, timeColIndex, startTime, endTime);
                if (timeMatch) {
                    fileData.add(row);
                }
            }
        }

        logger.debug("单个文件筛选完成：" + excelPath + "，筛选后数据行数：" + (fileData.size() - 1));
        return fileData;
    }

    private List<List<String>> readXlsxWithEventReader(String excelPath, List<String> targetHeaders) {
        try (OPCPackage pkg = openPackageReadOnly(excelPath)) {
            XSSFReader reader = new XSSFReader(pkg);
            SharedStrings sharedStrings = reader.getSharedStringsTable();
            StylesTable stylesTable = reader.getStylesTable();

            XMLReader parser = XMLReaderFactory.createXMLReader();

            // 遍历所有sheet读取，避免多sheet文件数据丢失（空sheet自动跳过）
            List<List<String>> fileData = new ArrayList<>();
            fileData.add(new ArrayList<>(targetHeaders));
            int totalRows = 0;
            Iterator<InputStream> sheets = reader.getSheetsData();
            while (sheets.hasNext()) {
                InputStream sheetStream = sheets.next();
                InputSource sheetSource = new InputSource(sheetStream);

                ExcelSheetHandlers.ExcelSheetHandler handler =
                    new ExcelSheetHandlers.ExcelSheetHandler(sharedStrings, stylesTable, targetHeaders);
                parser.setContentHandler(handler);
                parser.parse(sheetSource);
                sheetStream.close();

                totalRows += handler.getDataRows().size();
                fileData.addAll(handler.getDataRows());
            }

            logger.debug("单个XLSX文件读取完成：" + excelPath + "（有效数据行数：" + totalRows + "）");
            return fileData;

        } catch (Exception e) {
            throw ExcelReadException.ioError(excelPath, e);
        }
    }

    private List<List<String>> readXlsxWithNameAndTimeEventFilter(String excelPath, List<String> targetHeaders,
                                                                 String nameHeader, List<String> selectedNames,
                                                                 LocalDateTime startTime, LocalDateTime endTime) {
        try (OPCPackage pkg = openPackageReadOnly(excelPath)) {
            XSSFReader reader = new XSSFReader(pkg);
            SharedStrings sharedStrings = reader.getSharedStringsTable();
            StylesTable stylesTable = reader.getStylesTable();

            XMLReader parser = XMLReaderFactory.createXMLReader();

            // 遍历所有sheet读取，避免多sheet文件数据丢失（空sheet自动跳过）
            List<List<String>> allFilteredRows = new ArrayList<>();
            Iterator<InputStream> sheets = reader.getSheetsData();
            while (sheets.hasNext()) {
                InputStream sheetStream = sheets.next();
                InputSource sheetSource = new InputSource(sheetStream);

                ExcelSheetHandlers.ExcelSheetNameTimeFilterHandler handler =
                    new ExcelSheetHandlers.ExcelSheetNameTimeFilterHandler(
                        sharedStrings, stylesTable, targetHeaders, nameHeader, selectedNames, startTime, endTime
                    );
                parser.setContentHandler(handler);
                parser.parse(sheetSource);
                sheetStream.close();

                allFilteredRows.addAll(handler.getFilteredRows());
            }

            logger.debug("XLSX组合筛选读取完成：" + excelPath + "，筛选后数据行数：" + allFilteredRows.size());
            return allFilteredRows;

        } catch (Exception e) {
            throw ExcelReadException.ioError(excelPath, e);
        }
    }

    private List<List<String>> readXlsxWithUserModel(String excelPath, List<String> targetHeaders) {
        FileInputStream fis = null;
        Workbook workbook = null;
        List<List<String>> fileData = new ArrayList<>();

        try {
            fis = new FileInputStream(excelPath);
            workbook = WorkbookFactory.create(fis);

            // 遍历所有sheet读取，避免多sheet文件数据丢失（无表头的空sheet跳过）
            List<List<String>> dataRows = new ArrayList<>();
            boolean headerFound = false;
            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);
                logger.debug("读取XLSX Sheet：" + sheet.getSheetName() + "（总行数：" + (sheet.getLastRowNum() + 1) + "）");

                int headerRowIndex = headerResolver.findHeaderRow(sheet, targetHeaders);
                if (headerRowIndex == -1) {
                    logger.debug("Sheet未找到表头行，跳过：" + sheet.getSheetName());
                    continue;
                }
                headerFound = true;

                Map<String, Integer> headerMap = headerResolver.buildHeaderMap(sheet.getRow(headerRowIndex), targetHeaders);
                for (int i = headerRowIndex + 1; i <= sheet.getLastRowNum(); i++) {
                    Row row = sheet.getRow(i);
                    if (row == null) continue;

                    List<String> rowData = headerResolver.extractRowData(row, headerMap, targetHeaders, workbook);
                    if (cellExtractor.isRowEmpty(rowData)) continue;
                    dataRows.add(rowData);
                }
            }

            if (!headerFound) {
                throw ExcelReadException.headerNotFound(excelPath);
            }

            fileData.add(new ArrayList<>(targetHeaders));
            fileData.addAll(dataRows);
            logger.debug("XLSX用户模型读取完成：" + excelPath + "（有效数据行数：" + dataRows.size() + "）");

        } catch (Exception e) {
            throw ExcelReadException.ioError(excelPath, e);
        } finally {
            closeResources(fis, workbook);
        }
        return fileData;
    }

    private List<List<String>> readXlsWithUserModel(String excelPath, List<String> targetHeaders) {
        FileInputStream fis = null;
        Workbook workbook = null;
        List<List<String>> fileData = new ArrayList<>();

        try {
            fis = new FileInputStream(excelPath);
            workbook = new HSSFWorkbook(fis);

            // 遍历所有sheet读取，避免多sheet文件数据丢失（无表头的空sheet跳过）
            List<List<String>> dataRows = new ArrayList<>();
            boolean headerFound = false;
            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);
                logger.debug("读取XLS Sheet：" + sheet.getSheetName() + "（总行数：" + (sheet.getLastRowNum() + 1) + "）");

                int headerRowIndex = headerResolver.findHeaderRow(sheet, targetHeaders);
                if (headerRowIndex == -1) {
                    logger.debug("Sheet未找到表头行，跳过：" + sheet.getSheetName());
                    continue;
                }
                headerFound = true;

                Map<String, Integer> headerMap = headerResolver.buildHeaderMap(sheet.getRow(headerRowIndex), targetHeaders);
                for (int i = headerRowIndex + 1; i <= sheet.getLastRowNum(); i++) {
                    Row row = sheet.getRow(i);
                    if (row == null) continue;

                    List<String> rowData = headerResolver.extractRowData(row, headerMap, targetHeaders, workbook);
                    if (cellExtractor.isRowEmpty(rowData)) continue;
                    dataRows.add(rowData);
                }
            }

            if (!headerFound) {
                throw new RuntimeException("文件 " + excelPath + " 未找到表头行（未匹配到目标列）");
            }

            fileData.add(new ArrayList<>(targetHeaders));
            fileData.addAll(dataRows);
            logger.debug("XLS读取完成：" + excelPath + "（有效数据行数：" + dataRows.size() + "）");

        } catch (Exception e) {
            throw new ExcelReadException("读取XLS文件失败：" + e.getMessage(), excelPath, null, "IO操作", e);
        } finally {
            closeResources(fis, workbook);
        }
        return fileData;
    }

    private List<String> getFinalTargetHeaders(List<String> customCols) {
        if (this.configTargetHeaders != null && !this.configTargetHeaders.isEmpty()) {
            return this.configTargetHeaders;
        }
        if (customCols != null && !customCols.isEmpty()) {
            return customCols;
        }
        return null;
    }

    private boolean isExcelFile(File file) {
        if (file.isDirectory()) return false;
        String fileName = file.getName();
        
        if (fileName.startsWith("~$") || fileName.endsWith(".bak") || fileName.startsWith(".")) {
            return false;
        }
        String lowerName = fileName.toLowerCase();
        if (lowerName.contains("汇总") || lowerName.contains("分析结果") || lowerName.contains("报告") ||
            lowerName.contains("_result") || fileName.matches(".*_\\d{10,}\\.(xlsx|xls)")) {
            logger.debug("跳过输出结果文件：" + fileName);
            return false;
        }
        
        return lowerName.endsWith(".xlsx") || lowerName.endsWith(".xls");
    }

    /**
     * 递归收集目录下所有Excel文件（含子目录），按完整路径排序返回。
     * 适用于多批次调取数据：每批次一个子文件夹，选择根目录即可一次性加载全部。
     */
    private File[] collectExcelFilesRecursively(File dir) {
        List<File> result = new ArrayList<>();
        collectExcelFilesRecursively(dir, result);
        result.sort(Comparator.comparing(File::getAbsolutePath));
        return result.toArray(new File[0]);
    }

    private void collectExcelFilesRecursively(File dir, List<File> result) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) {
                // 跳过隐藏目录（如 .git、.svn）
                if (!child.getName().startsWith(".")) {
                    collectExcelFilesRecursively(child, result);
                }
            } else if (isExcelFile(child)) {
                result.add(child);
            }
        }
    }

    private void sortDataByTime(List<List<String>> data, int timeColIndex) {
        if (data.size() <= 1) return;

        List<List<String>> dataRows = data.subList(1, data.size());
        // 预解析时间键排序：每行仅解析一次，避免比较过程中重复解析（性能优化）
        dateTimeParser.sortRowsByTime(dataRows, timeColIndex);
    }

    private void closeResources(InputStream is, Workbook workbook) {
        try {
            if (is != null) is.close();
            if (workbook != null) workbook.close();
        } catch (Exception e) {
            logger.warn("警告：关闭资源失败：" + e.getMessage());
        }
    }
}