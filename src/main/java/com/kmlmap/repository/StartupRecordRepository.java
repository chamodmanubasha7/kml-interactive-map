package com.kmlmap.repository;

import com.kmlmap.entity.StartupRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Database access for {@link StartupRecord}; Spring Data writes the SQL. */
public interface StartupRecordRepository extends JpaRepository<StartupRecord, Long> {

    /** The 10 most recent starts, newest first. */
    List<StartupRecord> findTop10ByOrderByIdDesc();
}
