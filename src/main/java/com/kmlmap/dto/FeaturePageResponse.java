package com.kmlmap.dto;

import java.util.List;

/** One page of a file's placemarks. */
public record FeaturePageResponse(List<FeatureResponse> features, int page, int size, long totalFeatures,
                                  int totalPages) {
}
