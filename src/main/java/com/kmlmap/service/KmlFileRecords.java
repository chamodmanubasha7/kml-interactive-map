package com.kmlmap.service;

import com.kmlmap.dto.KmlFileResponse;

import java.util.Optional;

/** The database records of uploaded files, as the upload needs them. */
public interface KmlFileRecords {

    /** The account's own file that has exactly this content, if it uploaded it before. */
    Optional<KmlFileResponse> findBySha256(long ownerId, String sha256);

    /**
     * Saves the description of a stored file and all its placemarks in one transaction.
     *
     * @throws org.springframework.dao.DataIntegrityViolationException when the same content was saved meanwhile
     */
    KmlFileResponse create(long ownerId, String id, String originalFileName, long sizeBytes, String sha256, KmlSummary summary);
}
