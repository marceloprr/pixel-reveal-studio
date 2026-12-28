# Traditional Region-Based Coloring — Implementation Proposal

Status: **proposal only** (separate milestone). Pixel-based coloring remains the production engine.

## Why

Square pixel worksheets are great for Shorts pacing, but classic color-by-number books use irregular closed regions. That style usually looks smoother for cartoon characters once the paint is finished.

## Goals

- SVG templates with individually identifiable closed regions
- Per-region color numbers and target fills
- Region paint animations + SFX
- Smooth final cartoon artwork without a visible pixel grid
- Keep the existing pixel engine unchanged and selectable

## Suggested data model

```text
ColoringTemplate
  id, name, svgAssetId, viewBox
  regions[]:
    id, pathId, number, colorId, targetHex, paintOrder, centroid, bbox
ColorPalette (reuse)
AnimationSettings.mode = PIXEL | REGION
```

## Pipeline sketch

1. Author or import an SVG with closed paths (`id="r1"…`).
2. Map each path → region number + target color.
3. Timeline emits `REGION_PAINTED` instead of `CELL_PAINTED`.
4. Frame renderer fills paths with Java2D `GeneralPath` / Batik (or pre-rasterized region masks).
5. Final reveal hides numbers/outlines and shows the full filled illustration.

## Animation / audio

- Fill wipe or soft flood from region centroid (120–200 ms)
- Same pop / color-complete / celebration SFX vocabulary as pixels
- Quiz milestones keyed to region completion percent

## Risks

- SVG authoring cost vs procedural pixel art
- Complex path self-intersections / holes
- Preview/export parity for fonts and strokes
- Performance if tessellating many paths at 1080×1920×30

## Recommended milestone order

1. Schema + SVG loader + region paint in preview
2. Timeline + audio for regions
3. Export path + sample dinosaur SVG template
4. Studio toggle: Pixel | Region (default Pixel)
