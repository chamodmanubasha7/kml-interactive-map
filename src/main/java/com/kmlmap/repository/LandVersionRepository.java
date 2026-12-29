package com.kmlmap.repository;

import com.kmlmap.entity.LandVersion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface LandVersionRepository extends JpaRepository<LandVersion, Long> {

    @Query("""
            select v from LandVersion v where v.file.id = :fileId and v.featureIndex = :featureIndex
            order by v.versionNo desc""")
    List<LandVersion> history(@Param("fileId") String fileId, @Param("featureIndex") int featureIndex);

    @Query("""
            select v from LandVersion v where v.file.id = :fileId and v.featureIndex = :featureIndex
            and v.versionNo = :versionNo""")
    Optional<LandVersion> find(@Param("fileId") String fileId, @Param("featureIndex") int featureIndex,
                               @Param("versionNo") int versionNo);

    /** Highest version id per file: changes whenever any land of the file is saved (used as a cache key). */
    @Query(value = "select coalesce(max(id), 0) from land_versions where file_id = :fileId", nativeQuery = true)
    long revision(@Param("fileId") String fileId);

    @Query(value = """
            select v.file_id, max(v.id) from land_versions v join kml_files f on f.id = v.file_id
            where f.owner_id = :ownerId group by v.file_id""", nativeQuery = true)
    List<Object[]> revisions(@Param("ownerId") long ownerId);
}
