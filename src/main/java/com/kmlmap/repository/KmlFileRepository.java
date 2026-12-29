package com.kmlmap.repository;

import com.kmlmap.dto.StatsResponse;
import com.kmlmap.entity.KmlFile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/** Every query that serves a user names the owner, so one account never reads another account's files. */
public interface KmlFileRepository extends JpaRepository<KmlFile, String> {

    /** The files of one account, oldest first: the order in which they were uploaded. */
    List<KmlFile> findByOwnerIdOrderByUploadedAtAscIdAsc(long ownerId);

    Optional<KmlFile> findByIdAndOwnerId(String id, long ownerId);

    Optional<KmlFile> findByOwnerIdAndSha256(long ownerId, String sha256);

    @Query("select f.id from KmlFile f where f.ownerId = :ownerId")
    List<String> findIdsByOwnerId(@Param("ownerId") long ownerId);

    long countByOwnerId(long ownerId);

    /** The placemarks, land records and land information go too (ON DELETE CASCADE in the database). */
    @Modifying
    @Query(value = "delete from kml_files where owner_id = :ownerId", nativeQuery = true)
    int deleteAllOfOwner(@Param("ownerId") long ownerId);

    @Query("""
            select new com.kmlmap.dto.StatsResponse(
                count(f),
                coalesce(sum(case when f.visible = true then 1 else 0 end), 0),
                coalesce(sum(f.featureCount), 0),
                coalesce(sum(f.pointCount), 0),
                coalesce(sum(f.lineCount), 0),
                coalesce(sum(f.polygonCount), 0),
                coalesce(sum(f.mixedCount), 0),
                coalesce(sum(f.noLocationCount), 0),
                coalesce(sum(f.sizeBytes), 0))
            from KmlFile f where f.ownerId = :ownerId""")
    StatsResponse statistics(@Param("ownerId") long ownerId);
}
