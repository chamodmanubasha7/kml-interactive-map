package com.kmlmap.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Land information entered by the user. It is kept apart from what the KML file says and from what the server
 * calculates, and nothing in it is checked against an official register: it is what the user recorded.
 *
 * @param referenceNumber     the user's own reference (not the application's LAND-000123 number)
 * @param surveyDate          ISO date (yyyy-mm-dd), or null
 * @param recordedOwnership   ownership as the user recorded it; only accepted with ownershipAuthorised
 * @param ownershipAuthorised the user confirmed being authorised to record the ownership information (missing = no)
 * @param attributes          further property attributes as name/value pairs
 */
public record LandDetails(
        @Size(max = 255, message = "The land name can have at most 255 characters.") String name,
        @Size(max = 100, message = "The land reference can have at most 100 characters.") String referenceNumber,
        @Size(max = 4000, message = "The description can have at most 4,000 characters.") String description,
        @Size(max = 60, message = "The category can have at most 60 characters.") String category,
        @Size(max = 255, message = "The location can have at most 255 characters.") String location,
        @Size(max = 500, message = "The address can have at most 500 characters.") String address,
        @Size(max = 60, message = "The status can have at most 60 characters.") String status,
        @Size(max = 4000, message = "The notes can have at most 4,000 characters.") String notes,
        @Size(max = 100, message = "The survey plan reference can have at most 100 characters.") String surveyPlanReference,
        @Pattern(regexp = "^$|^\\d{4}-\\d{2}-\\d{2}$", message = "The survey date must be a date (yyyy-mm-dd).") String surveyDate,
        @Size(max = 255, message = "The land identification can have at most 255 characters.") String identification,
        @Size(max = 500, message = "The ownership information can have at most 500 characters.") String recordedOwnership,
        Boolean ownershipAuthorised,
        @Valid @Size(max = 50, message = "At most 50 additional attributes can be recorded.") List<Attribute> attributes) {

    public record Attribute(
            @NotBlank(message = "Every additional attribute needs a name.")
            @Size(max = 100, message = "An attribute name can have at most 100 characters.") String name,
            @Size(max = 1000, message = "An attribute value can have at most 1,000 characters.") String value) {
    }

    public static LandDetails empty() {
        return new LandDetails(null, null, null, null, null, null, null, null, null, null, null, null, false, List.of());
    }

    /** The same details with surrounding spaces removed, empty texts as null and control characters dropped. */
    public LandDetails cleaned() {
        List<Attribute> list = attributes == null ? List.of() : attributes.stream()
                .map(a -> new Attribute(clean(a.name()), clean(a.value())))
                .filter(a -> a.name() != null).toList();
        String ownership = clean(recordedOwnership);
        return new LandDetails(clean(name), clean(referenceNumber), cleanText(description), clean(category),
                clean(location), cleanText(address), clean(status), cleanText(notes), clean(surveyPlanReference),
                clean(surveyDate), clean(identification), ownership, ownership != null && Boolean.TRUE.equals(ownershipAuthorised), list);
    }

    /** One line: control characters (including line breaks) are removed. */
    private static String clean(String value) {
        if (value == null) {
            return null;
        }
        String s = value.replaceAll("[\\p{Cntrl}&&[^\\t]]", " ").replace('\t', ' ').strip();
        return s.isEmpty() ? null : s;
    }

    /** Several lines: line breaks are kept, other control characters removed. */
    private static String cleanText(String value) {
        if (value == null) {
            return null;
        }
        String s = value.replace("\r\n", "\n").replace('\r', '\n').replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "").strip();
        return s.isEmpty() ? null : s;
    }
}
