package com.kmlmap.platform.workspace;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Portfolio, land history, map layers and the account's own map workspace. */
@RestController
@RequestMapping("/api")
public class WorkspaceController {

    private final WorkspaceService workspace;
    private final PortfolioService portfolio;
    private final MapLayers layers;

    public WorkspaceController(WorkspaceService workspace, PortfolioService portfolio, MapLayers layers) {
        this.workspace = workspace;
        this.portfolio = portfolio;
        this.layers = layers;
    }

    @GetMapping("/portfolio")
    public PortfolioService.Overview overview() {
        return portfolio.overview();
    }

    @GetMapping("/portfolio/lands")
    public PortfolioService.Page lands(@ModelAttribute PortfolioService.Filter filter) {
        return portfolio.search(filter);
    }

    @GetMapping("/lands/{id}/timeline")
    public List<PortfolioService.Event> timeline(@PathVariable long id) {
        return portfolio.timeline(id);
    }

    @GetMapping("/map/layers")
    public Map<String, Object> layers() {
        return layers.config();
    }

    @GetMapping("/map/imagery-archive")
    public MapLayers.Archive imagery() {
        return layers.imagery();
    }

    @GetMapping("/map/views")
    public List<WorkspaceService.View> views() {
        return workspace.views();
    }

    @PostMapping("/map/views")
    @ResponseStatus(HttpStatus.CREATED)
    public List<WorkspaceService.View> addView(@RequestBody WorkspaceService.View v) {
        return workspace.addView(v);
    }

    @DeleteMapping("/map/views/{id}")
    public List<WorkspaceService.View> deleteView(@PathVariable long id) {
        return workspace.deleteView(id);
    }

    @GetMapping("/map/annotations")
    public List<WorkspaceService.Annotation> annotations() {
        return workspace.annotations();
    }

    @PostMapping("/map/annotations")
    @ResponseStatus(HttpStatus.CREATED)
    public WorkspaceService.Annotation addAnnotation(@RequestBody WorkspaceService.Annotation a) {
        return workspace.saveAnnotation(a, null);
    }

    @PutMapping("/map/annotations/{id}")
    public WorkspaceService.Annotation changeAnnotation(@PathVariable long id, @RequestBody WorkspaceService.Annotation a) {
        return workspace.saveAnnotation(a, id);
    }

    @DeleteMapping("/map/annotations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteAnnotation(@PathVariable long id) {
        workspace.deleteAnnotation(id);
    }

    @GetMapping("/portfolio/searches")
    public List<WorkspaceService.Search> searches() {
        return workspace.searches();
    }

    @PostMapping("/portfolio/searches")
    @ResponseStatus(HttpStatus.CREATED)
    public List<WorkspaceService.Search> addSearch(@RequestBody WorkspaceService.Search s) {
        return workspace.addSearch(s);
    }

    @DeleteMapping("/portfolio/searches/{id}")
    public List<WorkspaceService.Search> deleteSearch(@PathVariable long id) {
        return workspace.deleteSearch(id);
    }

    @PutMapping("/lands/{id}/bookmark")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void bookmark(@PathVariable long id) {
        workspace.bookmark(id, true);
    }

    @DeleteMapping("/lands/{id}/bookmark")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeBookmark(@PathVariable long id) {
        workspace.bookmark(id, false);
    }
}
