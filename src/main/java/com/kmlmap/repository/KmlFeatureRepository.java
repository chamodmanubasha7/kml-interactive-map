package com.kmlmap.repository;

import com.kmlmap.entity.KmlFeature;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface KmlFeatureRepository extends JpaRepository<KmlFeature, Long> {

    Page<KmlFeature> findByFileIdOrderByFeatureIndexAsc(String fileId, Pageable pageable);

    /**
     * Placemarks of the account's own files whose name (or, ranked lower, description) contains the text. The
     * comparison ignores upper/lower case and accents (MySQL collation utf8mb4_0900_ai_ci).
     * Names that start with the text come first. {@code !} escapes % and _ in the text.
     */
    @Query("""
            select f from KmlFeature f join fetch f.file
            where f.file.ownerId = :ownerId
              and (f.name like :contains escape '!' or f.description like :contains escape '!')
            order by
                case when f.name like :startsWith escape '!' then 0
                     when f.name like :contains escape '!' then 1
                     else 2 end,
                f.name, f.file.uploadedAt, f.featureIndex""")
    List<KmlFeature> search(@Param("ownerId") long ownerId, @Param("contains") String contains, @Param("startsWith") String startsWith,
                            Pageable pageable);
}
