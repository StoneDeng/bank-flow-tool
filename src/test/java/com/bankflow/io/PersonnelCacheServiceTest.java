package com.bankflow.io;

import com.bankflow.annotation.AnnotationService;
import com.bankflow.model.PersonnelRecord;
import com.bankflow.model.PersonnelRecord.FamilyMember;
import com.bankflow.model.PersonnelRecord.ResumeEntry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.YearMonth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PersonnelCacheServiceTest {

    @TempDir
    Path caseDir;

    @AfterEach
    void resetCaseDir() {
        AnnotationService.setCaseDir(null);
    }

    @Test
    void saveAndLoadRoundTrip() {
        AnnotationService.setCaseDir(caseDir.toString());

        PersonnelCacheService.save(record("张三"), "人事档案.xlsx", true);

        assertTrue(Files.exists(caseDir.resolve("人事档案缓存.json")));

        PersonnelRecord loaded = PersonnelCacheService.load("张三");
        assertNotNull(loaded);
        assertEquals("张三", loaded.getName());
        assertEquals("310101199001011234", loaded.getIdCard());

        assertEquals(1, loaded.getResumeEntries().size());
        ResumeEntry entry = loaded.getResumeEntries().get(0);
        assertEquals(YearMonth.of(2015, 7), entry.start);
        assertEquals(YearMonth.of(2019, 6), entry.end);
        assertFalse(entry.ongoing);
        assertEquals("A银行", entry.unit);
        assertEquals("客户经理", entry.position);

        assertEquals(1, loaded.getFamilyMembers().size());
        FamilyMember member = loaded.getFamilyMembers().get(0);
        assertEquals("配偶", member.relation);
        assertEquals("李四", member.name);
        assertEquals("某公司 职员", member.unitAndPosition);
    }

    @Test
    void ongoingPeriodIsRestored() {
        AnnotationService.setCaseDir(caseDir.toString());
        PersonnelRecord record = new PersonnelRecord();
        record.setName("王五");
        ResumeEntry entry = new ResumeEntry();
        entry.periodText = "2025.07-今";
        entry.unit = "B银行";
        record.getResumeEntries().add(entry);

        PersonnelCacheService.save(record, "", false);

        ResumeEntry loaded = PersonnelCacheService.load("王五").getResumeEntries().get(0);
        assertEquals(YearMonth.of(2025, 7), loaded.start);
        assertNull(loaded.end);
        assertTrue(loaded.ongoing);
    }

    @Test
    void loadIgnoresWhitespaceInName() {
        AnnotationService.setCaseDir(caseDir.toString());
        PersonnelCacheService.save(record("张 三"), "", false);

        assertNotNull(PersonnelCacheService.load("张三"));
    }

    @Test
    void saveKeepsOtherPeople() {
        AnnotationService.setCaseDir(caseDir.toString());
        PersonnelCacheService.save(record("张三"), "", false);
        PersonnelCacheService.save(record("李四"), "", false);

        assertNotNull(PersonnelCacheService.load("张三"));
        assertNotNull(PersonnelCacheService.load("李四"));
    }

    @Test
    void loadUnknownPersonReturnsNull() {
        AnnotationService.setCaseDir(caseDir.toString());
        PersonnelCacheService.save(record("张三"), "", false);

        assertNull(PersonnelCacheService.load("赵六"));
    }

    @Test
    void loadWithoutCaseDirReturnsNull() {
        AnnotationService.setCaseDir(null);
        assertNull(PersonnelCacheService.load("张三"));
    }

    private static PersonnelRecord record(String name) {
        PersonnelRecord record = new PersonnelRecord();
        record.setName(name);
        record.setIdCard("310101199001011234");
        ResumeEntry entry = new ResumeEntry();
        entry.periodText = "2015.07-2019.06";
        entry.unit = "A银行";
        entry.position = "客户经理";
        record.getResumeEntries().add(entry);
        FamilyMember member = new FamilyMember();
        member.relation = "配偶";
        member.name = "李四";
        member.unitAndPosition = "某公司 职员";
        record.getFamilyMembers().add(member);
        return record;
    }
}
