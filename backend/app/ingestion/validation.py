from dataclasses import dataclass
from hashlib import sha256
from pathlib import PurePath
from zipfile import BadZipFile, ZipFile


class UploadValidationError(ValueError):
    pass


@dataclass(frozen=True, slots=True)
class ValidatedUpload:
    filename: str
    extension: str
    content_type: str
    size_bytes: int
    checksum_sha256: str


ALLOWED_EXTENSIONS = {'.pdf', '.docx', '.xlsx', '.csv'}


def _safe_filename(filename: str) -> str:
    raw = (filename or '').strip()
    name = PurePath(raw).name
    if name != raw or '/' in raw or '\\' in raw:
        raise UploadValidationError('invalid_filename')
    if not name or name in {'.', '..'} or len(name) > 255:
        raise UploadValidationError('invalid_filename')
    if any(character in name for character in ('\x00', '\r', '\n')):
        raise UploadValidationError('invalid_filename')
    return name


def _verify_signature(extension: str, data: bytes) -> None:
    if extension == '.pdf' and not data.startswith(b'%PDF-'):
        raise UploadValidationError('invalid_pdf_signature')
    if extension in {'.docx', '.xlsx'}:
        try:
            with ZipFile(__import__('io').BytesIO(data)) as archive:
                names = set(archive.namelist())
                required = 'word/' if extension == '.docx' else 'xl/'
                if not any(name.startswith(required) for name in names):
                    raise UploadValidationError('invalid_office_signature')
        except BadZipFile as exc:
            raise UploadValidationError('invalid_office_signature') from exc
    if extension == '.csv':
        try:
            data.decode('utf-8-sig')
        except UnicodeDecodeError as exc:
            raise UploadValidationError('invalid_csv_encoding') from exc


def validate_upload(filename: str, content_type: str | None, data: bytes, max_size_bytes: int) -> ValidatedUpload:
    safe_name = _safe_filename(filename)
    extension = PurePath(safe_name).suffix.lower()
    if extension not in ALLOWED_EXTENSIONS:
        raise UploadValidationError('unsupported_file_type')
    if not data:
        raise UploadValidationError('empty_file')
    if len(data) > max_size_bytes:
        raise UploadValidationError('file_too_large')
    _verify_signature(extension, data)
    return ValidatedUpload(safe_name, extension, content_type or 'application/octet-stream', len(data), sha256(data).hexdigest())
