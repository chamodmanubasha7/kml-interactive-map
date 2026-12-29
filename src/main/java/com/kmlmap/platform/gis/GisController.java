package com.kmlmap.platform.gis;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Geometry calculations, neighbours, road access, terrain and environment. */
@RestController
@RequestMapping("/api")
public class GisController {

    private final GeometryOperations operations;
    private final RelationService relations;
    private final RoadAccessService roads;
    private final TerrainService terrain;
    private final EnvironmentService environment;

    public GisController(GeometryOperations operations, RelationService relations, RoadAccessService roads, TerrainService terrain, EnvironmentService environment) {
        this.operations = operations;
        this.relations = relations;
        this.roads = roads;
        this.terrain = terrain;
        this.environment = environment;
    }

    public record ProfileRequest(JsonNode line) {
    }

    /** Calculates; saves nothing. */
    @PostMapping("/geometry/operations")
    public GeometryOperations.Result operation(@RequestBody GeometryOperations.Request r) {
        return operations.run(r);
    }

    @GetMapping("/lands/{id}/neighbours")
    public RelationService.Neighbours neighbours(@PathVariable long id, @RequestParam(defaultValue = "100") double radius,
                                                 @RequestParam(defaultValue = "0.5") double tolerance) {
        return relations.neighbours(id, radius, tolerance);
    }

    @GetMapping("/lands/{id}/compare/{other}")
    public RelationService.Relation compare(@PathVariable long id, @PathVariable long other, @RequestParam(defaultValue = "0.5") double tolerance) {
        return relations.compare(id, other, tolerance);
    }

    @GetMapping("/portfolio/issues")
    public RelationService.Check issues() {
        return relations.checkAll();
    }

    @GetMapping("/lands/{id}/access")
    public RoadAccessService.AccessAnalysis access(@PathVariable long id, @RequestParam(defaultValue = "250") int radius) {
        return roads.analyse(id, radius);
    }

    @GetMapping("/lands/{id}/terrain")
    public ExternalStore.Stored terrain(@PathVariable long id) {
        return terrain.stored(id);
    }

    @PostMapping("/lands/{id}/terrain")
    public ExternalStore.Stored loadTerrain(@PathVariable long id) {
        return terrain.load(id);
    }

    @PostMapping("/lands/{id}/terrain/profile")
    public TerrainService.Profile profile(@PathVariable long id, @RequestBody ProfileRequest r) {
        return terrain.profile(id, r.line());
    }

    @GetMapping("/lands/{id}/environment")
    public ExternalStore.Stored environment(@PathVariable long id) {
        return environment.stored(id);
    }

    @PostMapping("/lands/{id}/environment")
    public ExternalStore.Stored loadEnvironment(@PathVariable long id) {
        return environment.load(id);
    }
}
