# Fictional documentation images

The six PNGs are generated illustrations of the v0.1.6 light-mode screens, based on the repository's [demo fixture](../../app/src/main/assets/demo.json), navigation drawables, and Compose labels. They are not native captures or evidence of device acceptance. The visible fictional-demo banner identifies their origin. No live screenshots were used as source images.

To regenerate the illustrations, use Python 3 with Pillow and svgpathtools installed, and Noto Sans and DejaVu Sans Mono fonts available. Run from the repository root:

```sh
python3 docs/screenshots/render_demo.py
```

This is a documentation-only utility, not a bridge command or Android build dependency. It reads the checked-in fixture and app icon paths only. The layout is an approximation; update the rendering and the visual guide when the native app layout or labels change. Review the generated PNGs at their native size before committing.

## Capturing actual Android demo screens later

1. Use a disposable test device or wait until the owner is finished monitoring live work. Stop background monitoring and select Disconnect / demo. Verify the app displays **Demo** (not Live). Do not interrupt actual engineering activity for documentation.
2. Capture Board, Agents, PRs and Alerts, then a demo attention detail or the fictional terminal screen. Demo links and real actions remain disabled.
3. Crop out Android status bar or any device-specific information if it is visible. Inspect every image for non-fictional content. Keep the entire image fictional; do not try to sanitize actual live terminal output by blurring or masking.
4. Keep Connection settings and protected approval review out of screenshots. Do not alter screenshot protection, expose pairing keys, or create a real approval for a screenshot.
5. Use descriptive filenames, update [the guide](../visual-guide.md) with the version and identify true native captures separately from illustrations.

Never commit live snapshots, credentials, machine details, pairing information, notification history or actual terminal output. Do not use private agent, ticket or PR data as screenshots in this repository.


The v0.1.25 Board and Agents illustrations are generated separately from entirely fictional hard-coded text. Run `python3 docs/screenshots/render_v0125.py` with Pillow and DejaVu Sans installed. They show updated controls, not native acceptance evidence.
