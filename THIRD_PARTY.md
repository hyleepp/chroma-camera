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

## Example presets and test images

[Kodak Gold 200](assets/examples/Kodak%20Gold%20200.xmp) and [Fujifilm Pro 400H](assets/examples/Fujifilm%20Pro%20400H.xmp) are unmodified film simulations from [peva3/EmulsionPresets](https://github.com/peva3/EmulsionPresets/tree/4312c978a3331ed69f87fd47c98a9c2a3caa2d26/Presets/Color-Negative), © 2026 peva3. The [MIT license](assets/licenses/EmulsionPresets-MIT.txt) is included in the APK and in XMP copies exported from these examples. The presets are independent interpretations of the named films. Chroma applies supported adjustments locally, without Adobe profiles or vendor sharpening.

The four [sample images](assets/licenses/sample-photographs.txt) come from [scikit-image](https://scikit-image.org/docs/stable/api/skimage.data.html). The README shows the rocket in a simulated viewfinder, a graded coffee image in the filter library and Chelsea in the editor.

| File | Source and credit | Terms |
| --- | --- | --- |
| [rocket.jpg](assets/proofs/rocket.jpg) | [Falcon 9 with DSCOVR](https://scikit-image.org/docs/stable/api/skimage.data.html#skimage.data.rocket), SpaceX | Public domain |
| [portrait.jpg](assets/proofs/portrait.jpg) | [Astronaut Eileen Collins](https://scikit-image.org/docs/stable/api/skimage.data.html#skimage.data.astronaut), NASA | Public domain |
| [coffee.jpg](assets/proofs/coffee.jpg) | [Coffee](https://scikit-image.org/docs/stable/api/skimage.data.html#skimage.data.coffee), Rachel Michetti, courtesy of Pikolo Espresso Bar | [CC0](https://creativecommons.org/publicdomain/zero/1.0/) |
| [chelsea.png](assets/proofs/chelsea.png) | [Chelsea](https://scikit-image.org/docs/stable/api/skimage.data.html#skimage.data.chelsea), Stefan van der Walt | [CC0](https://creativecommons.org/publicdomain/zero/1.0/) |

Rocket and Chelsea are byte-identical to the [scikit-image v0.25.2 files](https://github.com/scikit-image/scikit-image/tree/e8a42ba85aaf5fd9322ef9ca51bc21063b22fcae/skimage/data). Astronaut and coffee are SDR JPEG versions. The [SHA-256 manifest](third_party/SHA256SUMS) pins these images, both example XMPs, the model, AARs and LibRaw archive. The build works offline with the SDK and NDK installed. User photographs and private presets are excluded.
