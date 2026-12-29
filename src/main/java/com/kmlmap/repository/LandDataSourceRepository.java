package com.kmlmap.repository;

import com.kmlmap.entity.LandDataSource;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface LandDataSourceRepository extends JpaRepository<LandDataSource, Long> {

    Optional<LandDataSource> findByLandIdAndSourceTypeAndRadius(long landId, String sourceType, int radius);

    List<LandDataSource> findByLandIdAndSourceTypeOrderByRadius(long landId, String sourceType);

    @Modifying
    @Query(value = "delete from land_data_sources where file_id = :fileId and land_id is null", nativeQuery = true)
    void deleteFileSource(@Param("fileId") String fileId);

    @Modifying
    @Query(value = "delete from land_data_sources where land_id = :landId and source_type = 'OPENSTREETMAP' "
            + "and radius_m = :radius", nativeQuery = true)
    void deleteSurroundings(@Param("landId") long landId, @Param("radius") int radius);

    /** Files with polygons that have not been analysed with the given method yet. */
    @Query(value = """
            select f.id from kml_files f
            where (f.polygon_count > 0 or f.mixed_count > 0) and not exists (
                select 1 from land_data_sources s
                where s.file_id = f.id and s.source_type = 'KML_FILE' and s.method = :method)
            order by f.uploaded_at""", nativeQuery = true)
    List<String> findFilesToAnalyze(@Param("method") String method);
}
