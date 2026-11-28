"""Small maintained bilingual corpus. Runtime retrieval performs no Internet I/O."""
import asyncio
import hashlib
import json
import os
import tempfile
from urllib.parse import urljoin, urlsplit
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from html.parser import HTMLParser
from pathlib import Path

import httpx
from pydantic import AwareDatetime, Field
from p0.schemas import Model
from .schemas import Category, Knowledge, KnowledgeQuery, Locale, ProductKind, Source, Topic

SEED_CHECKED = datetime(2026, 11, 28, tzinfo=timezone(timedelta(hours=8)))
MAX_AGE = timedelta(days=30)
MAX_DOCUMENT_BYTES = 1_000_000


@dataclass(frozen=True)
class Document:
    id: str
    category: Category
    kind: ProductKind
    locale: Locale
    topics: tuple[Topic, ...]
    title: str
    url: str
    anchors: tuple[str, ...]
    applicability: str
    excerpt: str

    def source(self, observation):
        return Source(id=self.id, title=self.title, url=self.url, locale=self.locale,
                      applicability=self.applicability, excerpt=self.excerpt,
                      checked_at=observation.checked_at, version=observation.version)


DOCUMENTS = (
    Document("hunan-amr-packaged-food", "food", "packaged_food", "zh-CN",
             ("storage", "opened", "label"), "湖南省市场监督管理局｜食品“寿命”怎么算——保质期里的科学账",
             "https://amr.hunan.gov.cn/amr/xxx/xtdtx/202610/t20261019_34084044.html",
             ("保质期里的科学账", "包装", "开封后冷藏"),
             "适用于阅读预包装食品标签。需核对实际保存条件及是否开封。",
             "结合包装完整性、标签日期和要求的贮存条件核对食品。开封后的保存和使用以本品包装提示为准。"),
    Document("fda-food-storage", "food", "packaged_food", "en", ("storage", "label"),
             "FDA | Are You Storing Food Safely?",
             "https://www.fda.gov/consumers/consumer-updates/are-you-storing-food-safely",
             ("check storage directions on labels",),
             "General storage guidance for food packaged with storage directions.",
             "Check the storage instructions printed on the package. Refrigeration requirements can apply to foods beyond fresh produce, meat and dairy."),
    Document("fujian-health-cleaners", "household", "cleaner", "zh-CN", ("storage", "label"),
             "福建省卫健委｜家有孩子要小心！家家都有的这种东西，孩子容易误喝进医院！",
             "https://wjw.fj.gov.cn/ztzl/jkjy/jksh/202508/t20250820_6993777.htm",
             ("产品标识和说明书", "带锁的柜子"),
             "适用于家用清洁用品。具体要求以产品说明为准。",
             "核对产品标签和说明。清洁用品应与食物饮品分开存放，并放在儿童够不到的地方。"),
    Document("cdc-home-cleaning", "household", "cleaner", "en", ("storage", "label"),
             "CDC | When and How to Clean and Disinfect Your Home",
             "https://www.cdc.gov/hygiene/about/when-and-how-to-clean-and-disinfect-your-home.html",
             ("instructions on the product label", "out of the reach of children and pets"),
             "Applies to household surfaces and to the directions on home cleaning products.",
             "Use the product label to check surface suitability and directions. Keep household cleaning chemicals beyond the reach of children and pets."),
)
BY_ID = {document.id: document for document in DOCUMENTS}


class Observation(Model):
    checked_at: AwareDatetime
    version: str = Field(min_length=1, max_length=100)


class Catalog(Model):
    sources: dict[str, Observation] = Field(max_length=len(DOCUMENTS))


class PageText(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.ignored = None
        self.text = []
        self.links = []

    def handle_starttag(self, tag, attrs):
        if tag == "a":
            self.links.extend(value for key, value in attrs if key == "href" and value)
        if tag in {"script", "style", "noscript"} and self.ignored is None:
            self.ignored = tag

    def handle_endtag(self, tag):
        if tag == self.ignored:
            self.ignored = None

    def handle_data(self, value):
        if self.ignored is None:
            self.text.append(value)


def catalog_path():
    return Path(os.getenv("V15_KNOWLEDGE_PATH", ".cache/v15-knowledge/catalog.json"))


def normalize(value):
    return " ".join(value.casefold().split())


def seed():
    return Catalog(sources={
        document.id: Observation(checked_at=SEED_CHECKED,
            version="seed-" + hashlib.sha256(document.excerpt.encode()).hexdigest()[:24])
        for document in DOCUMENTS
    })


def load_catalog(path):
    if not path.is_file():
        return seed()
    if path.stat().st_size > 16_384:
        raise ValueError("Knowledge catalog exceeds size limit")
    catalog = Catalog.model_validate_json(path.read_bytes())
    if not catalog.sources.keys() <= BY_ID.keys():
        raise ValueError("Unlisted source in knowledge catalog")
    return catalog


class KnowledgeAgent:
    def __init__(self, path=None):
        self.path = path if path is not None else catalog_path()
        self.index = {
            (category, locale, topic): tuple(
                doc for doc in DOCUMENTS if doc.category == category and doc.locale == locale
                and (topic == "general" or topic in doc.topics)
            )
            for category in ("food", "household")
            for locale in ("zh-CN", "en")
            for topic in ("storage", "opened", "label", "general")
        }

    def retrieve(self, query: KnowledgeQuery, now):
        # A broad household category does not verify the required product subtype.
        if query.product_kind is None:
            return Knowledge(status="no_evidence", reason_codes=["PRODUCT_KIND_UNVERIFIED"])
        all_topics = self.index[query.category, query.locale, query.topic]
        documents = [doc for doc in all_topics if doc.kind == query.product_kind]
        if not documents:
            return Knowledge(status="no_evidence", reason_codes=["NO_APPLICABLE_SOURCE"])
        try:
            catalog = load_catalog(self.path)
        except (ValueError, OSError):
            return Knowledge(status="unavailable", reason_codes=["KNOWLEDGE_CATALOG_UNAVAILABLE"])
        sources = []
        for document in documents:
            entry = catalog.sources.get(document.id)
            if entry and timedelta(0) <= now - entry.checked_at <= MAX_AGE:
                sources.append(document.source(entry))
        if not sources:
            return Knowledge(status="unavailable", reason_codes=["KNOWLEDGE_REFRESH_REQUIRED"])
        return Knowledge(status="available", sources=sources, reason_codes=[])


async def fetch_source(client, document, now):
    # URL comes from the compiled registry, never a query, document/body, or redirect.
    async with client.stream("GET", document.url) as response:
        response.raise_for_status()
        content_type = response.headers.get("content-type", "").split(";", 1)[0].lower()
        if content_type not in {"text/html", "application/xhtml+xml"}:
            raise ValueError("Knowledge source did not return HTML")
        raw = bytearray()
        async for chunk in response.aiter_bytes():
            if len(raw) + len(chunk) > MAX_DOCUMENT_BYTES:
                raise ValueError("Knowledge source exceeds size limit")
            raw.extend(chunk)
        page = PageText()
        page.feed(raw.decode(response.encoding or "utf-8", errors="replace"))
    content = normalize(" ".join(page.text))
    if not all(normalize(anchor) in content for anchor in document.anchors):
        raise ValueError("Knowledge source requires review")
    return Observation(checked_at=now, version=hashlib.sha256(content.encode()).hexdigest())


def save_catalog(path, catalog):
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = None
    try:
        with tempfile.NamedTemporaryFile("w", encoding="utf-8", dir=path.parent, delete=False) as destination:
            temporary = Path(destination.name)
            destination.write(catalog.model_dump_json())
        os.replace(temporary, path)
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)


async def refresh(path, now, *, transport=None):
    try:
        known = load_catalog(path)
    except (OSError, ValueError):
        known = Catalog(sources={})
    failures = {}
    async with httpx.AsyncClient(timeout=8, follow_redirects=False, trust_env=False, transport=transport) as client:
        for document in DOCUMENTS:
            try:
                async with asyncio.timeout(10):
                    known.sources[document.id] = await fetch_source(client, document, now)
            except (httpx.HTTPError, TimeoutError):
                failures[document.id] = "SOURCE_UNAVAILABLE"
            except (ValueError, LookupError):
                # Changes to subject or applicability need review before reusing the summary.
                failures[document.id] = "SOURCE_CHANGED"
                known.sources.pop(document.id, None)
    save_catalog(path, known)
    return failures


async def discover(path, now, *, transport=None):
    """Collect same-host linked candidates for review without activating them."""
    candidates = {}
    async with httpx.AsyncClient(timeout=8, follow_redirects=False, trust_env=False, transport=transport) as client:
        for document in DOCUMENTS:
            try:
                async with client.stream("GET", document.url) as response:
                    response.raise_for_status()
                    raw = bytearray()
                    async for chunk in response.aiter_bytes():
                        if len(raw) + len(chunk) > MAX_DOCUMENT_BYTES:
                            raise ValueError("Discovery source exceeds size limit")
                        raw.extend(chunk)
                    page = PageText()
                    page.feed(raw.decode(response.encoding or "utf-8", errors="replace"))
                for href in page.links[:300]:
                    target = urlsplit(urljoin(document.url, href))
                    if (target.scheme != "https" or target.netloc != urlsplit(document.url).netloc
                            or target.username or target.password):
                        continue
                    url = target._replace(fragment="").geturl()
                    if url not in {doc.url for doc in DOCUMENTS}:
                        candidates[url] = {"url": url, "discovered_from": document.url,
                            "discovered_at": now.isoformat(), "status": "pending_review"}
                    if len(candidates) >= 100:
                        break
            except (httpx.HTTPError, ValueError, TimeoutError):
                continue
            if len(candidates) >= 100:
                break
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile("w", encoding="utf-8", dir=path.parent, delete=False) as file:
        temporary = Path(file.name)
        json.dump({"candidates": list(candidates.values())}, file, ensure_ascii=False)
    try:
        os.replace(temporary, path)
    finally:
        temporary.unlink(missing_ok=True)
    return len(candidates)


async def maintain():
    now = datetime.now(timezone.utc)
    failures = await refresh(catalog_path(), now)
    candidates = await discover(catalog_path().with_name("discovery-review.json"), now)
    return failures, candidates


if __name__ == "__main__":
    failures, candidates = asyncio.run(maintain())
    print(json.dumps({"failed_sources": failures, "review_candidates": candidates}, ensure_ascii=False))
    raise SystemExit(bool(failures))
