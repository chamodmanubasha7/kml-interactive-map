package com.kmlmap.repository;

import com.kmlmap.entity.LandEdit;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface LandEditRepository extends JpaRepository<LandEdit, Long> {

    @Query("select e from LandEdit e where e.file.id = :fileId and e.featureIndex = :featureIndex")
    Optional<LandEdit> find(@Param("fileId") String fileId, @Param("featureIndex") int featureIndex);

    /** The same, locked until the end of the transaction: two saves of one land cannot overlap. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from LandEdit e where e.file.id = :fileId and e.featureIndex = :featureIndex")
    Optional<LandEdit> findForUpdate(@Param("fileId") String fileId, @Param("featureIndex") int featureIndex);

    @Query("select e from LandEdit e where e.file.id = :fileId order by e.featureIndex")
    List<LandEdit> findByFile(@Param("fileId") String fileId);

    /** The edits of all files of an account. */
    @Query("select e from LandEdit e where e.file.ownerId = :ownerId")
    List<LandEdit> findByOwner(@Param("ownerId") long ownerId);
}
