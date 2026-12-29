package com.kmlmap.repository;

import com.kmlmap.entity.LandRecord;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface LandRecordRepository extends JpaRepository<LandRecord, Long> {

    @Query("""
            select l from LandRecord l join fetch l.file f join fetch l.measurement
            where f.ownerId = :ownerId and (:fileId is null or f.id = :fileId)
            order by f.uploadedAt, f.id, l.featureIndex""")
    List<LandRecord> list(@Param("ownerId") long ownerId, @Param("fileId") String fileId, Pageable pageable);

    /** A land record of any account: only LandService.find uses it, which then checks the account's rights. */
    @Query("""
            select l from LandRecord l join fetch l.file f join fetch l.measurement
            where l.id = :id""")
    Optional<LandRecord> findDetailed(@Param("id") long id);

    /** The database deletes the measurements, coordinates and nearby features too (ON DELETE CASCADE). */
    @Modifying
    @Query(value = "delete from land_records where file_id = :fileId", nativeQuery = true)
    void deleteOfFile(@Param("fileId") String fileId);
}
