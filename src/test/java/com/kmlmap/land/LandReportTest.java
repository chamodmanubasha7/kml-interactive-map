package com.kmlmap.land;

import com.kmlmap.config.LandProperties;
import com.kmlmap.dto.LandResponse;
import com.kmlmap.land.LandMeasurer.Result;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class LandReportTest {

    /** Also covers Sinhala names, a missing tile server and missing surroundings. */
    @Test
    void writesAReadablePdf() throws Exception {
        Result r = LandMeasurer.measure(LandMeasurerTest.lands("land-parcels.kml").get(1));
        LandProperties offline = new LandProperties(false, List.of(), "", "test", 10, 10);
        StaticMap.Picture picture = new StaticMap(new ExternalHttp(offline), offline)
                .draw(r.rings(), r.bounds(), r.centroidLatitude(), r.centroidLongitude(), PdfPages.pictureFont());
        assertThat(picture.background()).isFalse();
        Instant now = Instant.parse("2026-12-18T10:00:00Z");
        LandResponse land = new LandResponse(7, LandResponse.reference(7),
                new LandResponse.KmlInformation("id", "land.kml", now, 900, "ab".repeat(32), null, 3, 1,
                        "ශ්‍රී ලංකාව நிலம் Land", null, null, "Polygon", 1, 2, r.pointCount(), null, null, null,
                        Map.of("owner note\u0001", "x".repeat(300))),
                new LandResponse.Measurements(LandResponse.Area.of(r.netArea()), LandResponse.Area.of(r.outerArea()),
                        LandResponse.Area.of(r.holeArea()), r.outerPerimeter(), r.holePerimeter(),
                        r.outerPerimeter() + r.holePerimeter(), r.centroidLatitude(), r.centroidLongitude(), true,
                        r.bounds(), r.width(), r.height(), LandMeasurer.METHOD, now),
                r.rings().stream().map(p -> new LandResponse.Part(p.section(), p.ring(), "", p.points().size(), p.area(),
                        p.perimeter())).toList(), List.of("A warning"),
                LandResponse.EditInformation.unedited("ශ්‍රී ලංකාව நிலம் Land", null));
        byte[] bytes;
        try (PdfPages pdf = new PdfPages("Test")) {
            bytes = LandReportService.write(pdf, land, r.rings(), null, picture);
        }
        try (PDDocument document = Loader.loadPDF(bytes)) {
            String text = new PDFTextStripper().getText(document);
            assertThat(document.getNumberOfPages()).isGreaterThan(1);
            assertThat(text).contains("LAND-000007", "Area measurements", "Not in the KML file", "not an official survey",
                    "79.864", "have not been looked up", "Please check: A warning");
        }
    }
}
