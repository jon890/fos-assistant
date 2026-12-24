"""프로세스 안에서만 Pillow 설정을 바꾸고 첫 표시 프레임을 PNG로, 한도를 넘으면 JPEG로 만든다."""
import io
import warnings

from image_headers import preflight

MAX_RESULT_PIXELS = 16_000_000
# Control Plane 의 AttachmentInspection.MAX_OUTPUT_BYTES 와 같다. 구독으로 부르는 Claude 는 base64 가 5MB 를 넘는
# 이미지가 한 장만 있어도 요청 전체를 거절한다(hermes/docs/contract/runs-api.md).
MAX_OUTPUT = 3_000_000
# 한도를 넘을 때 차례로 써 보는 품질이다. 화소는 줄이지 않는다.
JPEG_QUALITIES = (92, 85, 75, 60)


class ResultLimit(ValueError):
    def __init__(self, width, height):
        self.width, self.height = width, height


class LimitedWriter(io.BytesIO):
    def __init__(self):
        super().__init__()
        self.written = 0

    def write(self, data):
        if self.written + len(data) > MAX_OUTPUT:
            raise OverflowError("result limit")
        written = super().write(data)
        self.written += written
        return written


def encode(rgba):
    """PNG 로 만들고, 한도를 넘으면 화소를 그대로 둔 JPEG 로 만든다. JPEG 에는 투명이 없어 흰 바탕에 합성한다."""
    from PIL import Image
    try:
        with LimitedWriter() as output:
            rgba.save(output, format="PNG")
            return "image/png", output.getvalue()
    except OverflowError:
        pass
    with Image.new("RGB", rgba.size, "white") as flat:
        flat.paste(rgba, mask=rgba.getchannel("A"))
        for quality in JPEG_QUALITIES:
            with io.BytesIO() as output:
                flat.save(output, format="JPEG", quality=quality)
                if output.tell() <= MAX_OUTPUT:
                    return "image/jpeg", output.getvalue()
    raise OverflowError("result limit")


def convert(raw, mime, region, overview=False, details=None):
    if overview and region is not None:
        raise ValueError("overview excludes region")
    expected = preflight(raw, mime)
    from PIL import Image, ImageOps, features
    if mime == "image/webp" and not features.check("webp"):
        raise ValueError("WebP codec unavailable")
    Image.MAX_IMAGE_PIXELS = 60_000_000
    with warnings.catch_warnings():
        warnings.simplefilter("error", Image.DecompressionBombWarning)
        format = {"image/webp": "WEBP", "image/gif": "GIF", "image/png": "PNG", "image/jpeg": "JPEG"}[mime]
        with Image.open(io.BytesIO(raw), formats=[format]) as image:
            if image.size != expected:
                raise ValueError("codec dimensions mismatch")
            orientation = image.getexif().get(274, 1)
            width, height = image.size[::-1] if orientation in {5, 6, 7, 8} else image.size
            if details is not None:
                details.update(display_width=width, display_height=height, orientation_applied=True, overview=overview)
            area = region or [0, 0, width, height]
            x1, y1, x2, y2 = area
            if not (0 <= x1 < x2 <= width and 0 <= y1 < y2 <= height):
                raise ValueError("invalid display region")
            if not overview and (x2 - x1) * (y2 - y1) > MAX_RESULT_PIXELS:
                raise ResultLimit(width, height)
            if overview and mime == "image/jpeg":
                image.draft("RGB", (1600, 1600))
            image.seek(0)
            image.load()
            displayed = ImageOps.exif_transpose(image)
            try:
                if overview:
                    displayed.thumbnail((1600, 1600), Image.Resampling.LANCZOS)
                    area = [0, 0, displayed.width, displayed.height]
                with displayed.crop(tuple(area)) as cropped, cropped.convert("RGBA") as rgba:
                    if details is not None:
                        details.update(result_width=rgba.width, result_height=rgba.height)
                    rgba.info.clear()
                    try:
                        result_mime, body = encode(rgba)
                    except OverflowError:
                        raise ResultLimit(width, height) from None
                    if details is not None:
                        details["mime"] = result_mime
                    return body
            finally:
                if displayed is not image:
                    displayed.close()
