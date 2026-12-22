"""Write the app mark to its SVG and Android files. One set of paths, five files."""
import pathlib

ROOT = pathlib.Path(__file__).resolve().parents[2]
RES = ROOT / "android/app/src/main/res/drawable"
MINT, IVORY, PINE = "#7BF2BC", "#F5FFF2", "#073832"
PARCELS = [
    "M35 28H46Q49 28 49 31V50H32V31Q32 28 35 28Z",
    "M56 28H73Q76 28 76 31V36H53V31Q53 28 56 28Z",
    "M53 41.5H76V50H53Z",
]
# A straight-sided stock bin: a rim, a wall and the slot to carry it by.
BIN = "M27 54H81Q84 54 84 57V59Q84 62 81 62H80V74Q80 80 74 80H34Q28 80 28 74V62H27Q24 62 24 59V57Q24 54 27 54ZM46 66Q43 66 43 69Q43 72 46 72H62Q65 72 65 69Q65 66 62 66Z"


def vector(size, scale, parcel, bin_):
    paths = [f'        <path android:fillColor="{parcel}" android:pathData="{p}"/>' for p in PARCELS]
    paths.append(f'        <path android:fillColor="{bin_}" android:fillType="evenOdd" android:pathData="{BIN}"/>')
    return "\n".join([
        f'<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="{size}dp" android:height="{size}dp" android:viewportWidth="108" android:viewportHeight="108">',
        f'    <group android:pivotX="54" android:pivotY="54" android:scaleX="{scale}" android:scaleY="{scale}">',
        *paths, "    </group>", "</vector>", ""])


def svg(back, parcel, bin_):
    ground = f'<rect width="108" height="108" rx="24" fill="{back}"/>' if back else ""
    shapes = "".join(f'<path fill="{parcel}" d="{p}"/>' for p in PARCELS)
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108" role="img" aria-label="ERP Mobile">{ground}{shapes}<path fill="{bin_}" fill-rule="evenodd" d="{BIN}"/></svg>\n'


if __name__ == "__main__":
    out = {
        RES / "mark.xml": vector(108, 1.35, MINT, IVORY),
        RES / "ic_front.xml": vector(108, 0.88, MINT, IVORY),
        RES / "ic_mono.xml": vector(108, 0.88, "#FFFFFF", "#FFFFFF"),
        RES / "ic_notify.xml": vector(24, 1.55, "#FFFFFF", "#FFFFFF"),
        ROOT / "design/logo/mark.svg": svg(PINE, MINT, IVORY),
        ROOT / "design/logo/mono.svg": svg("", "#000000", "#000000"),
    }
    for path, text in out.items():
        path.write_text(text, encoding="utf8", newline="\n")
