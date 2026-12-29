# Credits

## Aerial photographs

Every photograph on the site comes from **USGS, The National Map** (service *USGSImageryOnly*, orthoimagery of the
National Agriculture Imagery Program, NAIP). Works of the U.S. Geological Survey are in the public domain in the
United States. The USGS asks for the credit "U.S. Geological Survey".

Source: https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer
Terms: https://www.usgs.gov/information-policies-and-instructions/copyrights-and-credits

| Files in `src/main/resources/static/images/land/` | Place | Used on |
|---|---|---|
| `valley-1280.webp`, `valley-1920.webp`, `valley-2560.webp` | Bend of the Palouse River near Glenwood, Whitman County, Washington | Homepage |
| `parcel-800.webp`, `parcel-1400.webp`, `parcel-2200.webp` | The same bend, closer | Homepage, About |

| Files in `src/main/resources/static/images/places/` | Place | Used on |
|---|---|---|
| `horseshoe.webp` | Horseshoe Bend, Arizona | Homepage, Choose a new password |
| `skagit.webp` | Skagit Valley, Washington | Homepage, Create account, KML Files |
| `crater.webp` | Crater Lake, Oregon | Homepage, Forgot password |
| `pivots.webp` | Irrigated fields, Kansas | Homepage, server error page |
| `glacier.webp` | Glacier National Park, Montana | Homepage, Log in |
| `lookout.webp` | Cape Lookout, North Carolina | Homepage, Confirm your email |
| `saltlake.webp` | Great Salt Lake, Utah | Homepage, page not found |
| `rainier.webp` | Mount Rainier, Washington | Homepage |

The pictures were cropped, joined from tiles and compressed. Nothing was painted in or removed. The outline on top is
the "Sample parcel": it follows the edges of a field and is not a registered property.

## Contour lines

`images/land/contours.svg` shows the real ground of the same valley: lines every 10 metres between 620 and 780 metres,
made from the **USGS 3D Elevation Program (3DEP)** elevation service (public domain) and placed on the photograph by
coordinates. Service: https://elevation.nationalmap.gov/arcgis/rest/services/3DEPElevation/ImageServer

## The valley in three dimensions

`images/terrain/` holds the ground of the same valley for the opening of the homepage: `heights.webp` (elevation from
**USGS 3DEP**) and `wide-2048.webp` (photograph from **USGS, The National Map**), both 24 kilometres across. The page
draws them with WebGL. Heights are drawn 2.4 times larger than they are, so that gentle slopes can be seen; sky, light
and haze are added by the drawing. `valley-3d*.webp` are still pictures of that drawing, used on About and Profile, and
on the homepage when WebGL or motion is not available.

## Pictures of the application

`images/home/` holds two pages of a PDF report this application made for the sample parcel; the map on it contains data
© OpenStreetMap contributors. Roads, rivers and buildings in "Explore What Surrounds You." are OpenStreetMap data from
28 December 2026.

## Map services

| Service | Credit and terms |
|---|---|
| Street map, surroundings | © OpenStreetMap contributors, Open Database License 1.0: https://www.openstreetmap.org/copyright |
| Satellite imagery | Esri World Imagery, under Esri's terms: https://goto.arcgisonline.com/maps/World_Imagery |
| Earlier satellite pictures | Esri World Imagery Wayback, under Esri's terms: https://livingatlas.arcgis.com/wayback/ |
| Heights | Terrain Tiles, Tilezen and the data providers it lists: https://github.com/tilezen/joerd/blob/master/docs/attribution.md |
| Protected areas | UNEP-WCMC and IUCN, World Database on Protected Areas: https://www.protectedplanet.net/en/legal (commercial use needs permission) |
| Land cover | Impact Observatory, Microsoft and Esri, CC BY 4.0 |
| River floods | Contains Copernicus Emergency Management Service information (GloFAS): https://global-flood.emergency.copernicus.eu |
| Surface water | Source: EC JRC/Google: https://global-surface-water.appspot.com |
| Wetlands (United States) | U.S. Fish and Wildlife Service, National Wetlands Inventory |

## Typeface, icons and libraries

All are served by the application itself; the licence is in the folder of each one.

| Item | Folder in `static/vendor/` | Licence |
|---|---|---|
| Inter 4.1, Rasmus Andersson | `inter-4.1` | SIL Open Font License 1.1 |
| Bootstrap Icons 1.13.2 | `bootstrap-icons-1.13.2` | MIT |
| Bootstrap 5.3.9 | `bootstrap-5.3.9` | MIT |
| Leaflet 1.9.4 | `leaflet-1.9.4` | BSD 2-Clause |
| Leaflet.markercluster 1.5.3 | `leaflet.markercluster-1.5.3` | MIT |
| Leaflet-Geoman 2.20.9 | `leaflet-geoman-2.20.9` | MIT |
| GSAP 3.15.1 with ScrollTrigger, homepage only | `gsap-3.15.1` | GSAP Standard "no charge" licence: https://gsap.com/standard-license |
| toGeoJSON 7.1.4 | `togeojson-7.1.4` | BSD 2-Clause |

## Libraries on the server

| Item | Licence |
|---|---|
| GeographicLib-Java 2.1 | MIT |
| JTS Topology Suite 1.20 | EPL 2.0 or EDL 1.0 |
| Proj4J 1.5 | Apache 2.0; EPSG data under the EPSG terms of use |
| Apache PDFBox 3 | Apache 2.0 |
| SQLite JDBC | Apache 2.0 |
| Anthropic Java SDK | MIT |
