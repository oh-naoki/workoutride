"""行儀のよいHTTP取得: 間隔制限・robots.txt・ローカルキャッシュ・アクセス制限の検知。"""
from __future__ import annotations

import logging
import re
import time
import urllib.robotparser
from pathlib import Path
from urllib.parse import urlsplit

import requests

log = logging.getLogger(__name__)

MIN_INTERVAL = 2.0          # これより短い間隔は指定されても使わない
DEFAULT_INTERVAL = 3.0
BLOCK_STATUSES = {400, 403, 429}
DEFAULT_USER_AGENT = "keiba-predictor/0.1 (personal, non-commercial analysis; 1 req / 3 s)"


class AccessBlocked(RuntimeError):
    """400/403/429 が続いたとき。アクセス制限とみなして全体を止める。"""


class FetchError(RuntimeError):
    """リトライしても取れなかったとき（このページだけ飛ばす）。"""


class DisallowedByRobots(RuntimeError):
    """robots.txt で禁止されているとき。"""


def decode_html(raw: bytes) -> str:
    """meta の charset を見て復号する（netkeiba は EUC-JP のページが多い）。"""
    head = raw[:4096].decode("ascii", errors="ignore")
    m = re.search(r"charset=[\"']?([\w\-]+)", head, re.I)
    candidates = [m.group(1)] if m else []
    candidates += ["utf-8", "euc_jp", "cp932"]
    for enc in candidates:
        try:
            return raw.decode(enc)
        except (LookupError, UnicodeDecodeError):
            continue
    return raw.decode("euc_jp", errors="replace")


class Fetcher:
    def __init__(
        self,
        raw_dir: Path | str = "data/raw",
        interval: float = DEFAULT_INTERVAL,
        block_threshold: int = 3,
        user_agent: str = DEFAULT_USER_AGENT,
        timeout: float = 30.0,
        offline: bool = False,
    ):
        self.raw_dir = Path(raw_dir)
        self.interval = max(float(interval), MIN_INTERVAL)
        self.block_threshold = block_threshold
        self.user_agent = user_agent
        self.timeout = timeout
        self.offline = offline   # True ならキャッシュだけを読む
        self.session = requests.Session()
        self.session.headers.update({"User-Agent": user_agent, "Accept-Language": "ja"})
        self._last_request = 0.0
        self._consecutive_blocks = 0
        self._robots: dict[str, urllib.robotparser.RobotFileParser] = {}
        self._robots_unavailable: dict[str, str] = {}   # host -> robots.txt が取れなかった理由
        self.n_network = 0
        self.n_cache = 0

    # ---------- キャッシュ ----------
    def cache_path(self, url: str) -> Path:
        u = urlsplit(url)
        path = u.path.strip("/") or "index"
        if u.query:
            path += "__" + re.sub(r"[^0-9A-Za-z=_\-]", "_", u.query)
        if not path.endswith((".html", ".txt")):
            path += ".html"
        return self.raw_dir / u.netloc / path

    def is_cached(self, url: str) -> bool:
        return self.cache_path(url).exists()

    # ---------- ネットワーク ----------
    def _wait(self) -> None:
        elapsed = time.monotonic() - self._last_request
        if elapsed < self.interval:
            time.sleep(self.interval - elapsed)
        self._last_request = time.monotonic()

    def _request(self, url: str) -> requests.Response:
        """間隔を守って1回GETし、アクセス制限の兆候を数える。5xx/通信エラーは少しだけ再試行。"""
        last_err: Exception | None = None
        for attempt in range(3):
            self._wait()
            self.n_network += 1
            try:
                resp = self.session.get(url, timeout=self.timeout)
            except requests.RequestException as e:
                last_err = e
                log.warning("通信エラー (%s) %s", e.__class__.__name__, url)
                time.sleep(self.interval * (attempt + 1))
                continue
            if resp.status_code in BLOCK_STATUSES:
                self._consecutive_blocks += 1
                log.warning("HTTP %s (%d回連続) %s", resp.status_code, self._consecutive_blocks, url)
                if self._consecutive_blocks >= self.block_threshold:
                    raise AccessBlocked(
                        f"HTTP {resp.status_code} が {self._consecutive_blocks} 回続いたため、"
                        "アクセス制限とみなして停止します。時間をおくか、取得方法を見直してください。"
                    )
                return resp
            if resp.status_code >= 500:
                last_err = FetchError(f"HTTP {resp.status_code}")
                log.warning("HTTP %s %s（再試行 %d）", resp.status_code, url, attempt + 1)
                time.sleep(self.interval * (attempt + 1))
                continue
            self._consecutive_blocks = 0
            return resp
        raise FetchError(f"{url}: {last_err}")

    # ---------- robots.txt ----------
    def _robots_for(self, url: str) -> urllib.robotparser.RobotFileParser:
        u = urlsplit(url)
        host = u.netloc
        if host in self._robots:
            return self._robots[host]
        robots_url = f"{u.scheme}://{host}/robots.txt"
        rp = urllib.robotparser.RobotFileParser(robots_url)
        path = self.cache_path(robots_url)
        # robots.txt は1日ごとに取り直す
        if path.exists() and (time.time() - path.stat().st_mtime) < 86400:
            rp.parse(path.read_text(encoding="utf-8", errors="replace").splitlines())
        elif self.offline:
            if path.exists():
                rp.parse(path.read_text(encoding="utf-8", errors="replace").splitlines())
            else:
                rp.disallow_all = True
        else:
            resp = self._request(robots_url)
            log.info("robots.txt %s → HTTP %s", host, resp.status_code)
            if resp.status_code == 200:
                text = resp.content.decode("utf-8", errors="replace")
                self._atomic_write(path, text.encode("utf-8"))
                rp.parse(text.splitlines())
            elif resp.status_code in (401, 403) or resp.status_code in BLOCK_STATUSES:
                # 確認できないので、安全側に倒して全面禁止として扱う
                log.warning("robots.txt を取得できません (HTTP %s)。%s へのアクセスはしません。",
                            resp.status_code, host)
                rp.disallow_all = True
                self._robots_unavailable[host] = f"robots.txt が HTTP {resp.status_code}"
            else:  # 404 など: robots.txt なし = 制限なし
                rp.allow_all = True
        self._robots[host] = rp
        return rp

    def allowed(self, url: str) -> bool:
        return self._robots_for(url).can_fetch(self.user_agent, url)

    # ---------- 公開API ----------
    def get(self, url: str, use_cache: bool = True) -> str | None:
        """HTMLを返す。404 なら None。キャッシュがあればネットに行かない。"""
        path = self.cache_path(url)
        if use_cache and path.exists():
            self.n_cache += 1
            return decode_html(path.read_bytes())
        if self.offline:
            return None
        if not self.allowed(url):
            why = self._robots_unavailable.get(urlsplit(url).netloc)
            if why:
                raise AccessBlocked(f"{why} で確認できないため、アクセスしません（{url}）。"
                                    "サイト側でアクセスが制限されている可能性があります。")
            raise DisallowedByRobots(url)
        resp = self._request(url)
        if resp.status_code == 404:
            return None
        if resp.status_code != 200:
            raise FetchError(f"HTTP {resp.status_code} {url}")
        self._atomic_write(path, resp.content)
        return decode_html(resp.content)

    @staticmethod
    def _atomic_write(path: Path, data: bytes) -> None:
        """中断しても壊れたファイルが残らないよう、一時ファイル経由で書く。"""
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(path.suffix + ".part")
        tmp.write_bytes(data)
        tmp.replace(path)
