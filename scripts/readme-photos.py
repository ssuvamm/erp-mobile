"""Turn photos of scripts/tour.sh into the pictures of the README: no status bar, half size."""
from PIL import Image

PHOTOS = {
    "home": "01-home", "work": "21-work", "list": "03-list", "document": "05-document", "job": "11-job",
    "item": "18-row", "report": "13-report", "home-dark": "01-home-dark",
}
for name, photo in PHOTOS.items():
    image = Image.open(f"screenshots/tour/{photo}.png").convert("RGB").crop((0, 132, 1080, 2344))
    image.resize((540, 1106), Image.LANCZOS).save(f"docs/images/{name}.png", optimize=True)
