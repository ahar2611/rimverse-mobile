"""The app's texts by name, in one language."""
import functools, html, os, re


@functools.lru_cache(None)
def words(res, lang):
    out = {}
    for d in ("values", {"en": "values", "id": "values-in"}.get(lang, "values-" + lang.replace("-", "-r"))):
        for f in sorted(os.listdir(os.path.join(res, d))):
            if f.startswith("strings"):
                for m in re.finditer(r'<string name="(\w+)"[^>]*>(.*?)</string>', open(os.path.join(res, d, f), encoding="utf-8").read(), re.S):
                    out[m[1]] = html.unescape(m[2]).replace("\\'", "'").replace('\\"', '"').replace("\\n", "\n").replace("\\@", "@")
    return out
