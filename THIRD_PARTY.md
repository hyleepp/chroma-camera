# Third-party materials

The root Apache-2.0 license applies to original Chroma code. The following components and reference photographs retain their own terms.

| Component | Files | License and source |
| --- | --- | --- |
| LibRaw 0.22.2 | [Unmodified source archive](assets/licenses/LibRaw-0.22.2.tar.gz) included in source and APK | [CDDL 1.0](assets/licenses/LibRaw-CDDL.txt) option of the [LibRaw dual license](https://www.libraw.org/about). See [copyright and bundled components](assets/licenses/LibRaw-COPYRIGHT.txt). |
| Android NDK runtime | Statically linked into libchromaraw.so | [Android NDK notices](assets/licenses/Android-NDK-NOTICE.txt) |
| Google AI Edge LiteRT 1.4.1 | [Android AARs](third_party/litert) | [Apache 2.0 and accompanying notices](assets/licenses/litert.txt) |
| TensorFlow EfficientDet Lite0 V1 | [Quantized model](assets/efficientdet_lite0.tflite) | Apache 2.0 as recorded in the model metadata. [Model and runtime download URLs and digests](assets/licenses/subject-detection.txt). |
| Chroma Interface and Chroma Scale | [Renamed subsets](res/font) derived from IBM Plex | [SIL Open Font License 1.1](assets/licenses/OFL-IBMPlex.txt), [IBM Plex](https://github.com/IBM/plex) |
| Chroma Folio | [Renamed subset](res/font/folio_text.otf) derived from Source Han Serif | [SIL Open Font License 1.1](assets/licenses/OFL-SourceHanSerif.txt), [Source Han Serif](https://github.com/adobe-fonts/source-han-serif) |

The [reference photographs](assets/licenses/sample-photographs.txt) in the filter library are local SDR JPEGs. The README montage uses the lake and coffee images in a simulated viewfinder and shows a framed render of the lake.

- Mountain lake by Luca Bravo, [image](https://images.unsplash.com/photo-1470770841072-f978cf4d019e) via Unsplash, [Unsplash License](https://unsplash.com/license).
- Coffee cup by Rachel Michetti, courtesy of Pikolo Espresso Bar, [scikit-image coffee](https://scikit-image.org/docs/stable/api/skimage.data.html#skimage.data.coffee), CC0.
- Portrait of Eileen Collins, NASA, [scikit-image astronaut](https://scikit-image.org/docs/stable/api/skimage.data.html#skimage.data.astronaut), U.S. government work.

The model, AARs and LibRaw archive are pinned by [SHA-256](third_party/SHA256SUMS). They are distributed here so builds can run offline after the SDK and NDK have been installed. Imported creative presets and user photographs are not included.
