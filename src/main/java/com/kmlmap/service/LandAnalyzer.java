package com.kmlmap.service;

/** Called after an upload has been saved, to measure the land polygons of the file. */
@FunctionalInterface
public interface LandAnalyzer {

    /** Analyses the polygons of a stored file. Must not throw: the upload itself has already succeeded. */
    void analyzeUploaded(String fileId);
}
