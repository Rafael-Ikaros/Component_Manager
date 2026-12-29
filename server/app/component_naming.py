"""Suggest names for new records from explicit specification fields."""
import re
import unicodedata

_NUMBER = r"\d+(?:\.\d+)?"
_VOLTS = rf"{_NUMBER}\s*[mMkK]?V(?:\s*[-~–]\s*{_NUMBER}\s*[mMkK]?V)?"
_AMPS = rf"{_NUMBER}\s*[numµμ]?A"
_TOLERANCE = rf"(?:±|\+/-)\s*{_NUMBER}\s*(?:%|[pnumµμ]?[FH]|[mMkK]?Ω)"
_UNIT_SUFFIX = re.compile(r"\s*[（(]([pnumkKMµμ]?[FHVΩWA]|%)[）)]$")
_BRANDS = {
    "samsung electro-mechanics": "三星电机", "samsung": "三星",
    "yageo": "国巨", "fojan": "富捷", "chinocera": "华瓷", "hre": "芯声",
    "murata": "村田", "tdk": "东电化", "cjiang": "长江微电",
    "uni-royal": "厚声", "guangdong hottech": "合科泰", "sunlord": "顺络",
}
_COLORS = {"red": "红色", "yellow": "黄色", "blue": "蓝色", "green": "绿色",
           "white": "白色", "orange": "橙色", "violet": "紫色", "yellowgreen": "黄绿色", "puregreen": "翠绿色"}
_PASSIVES = {
    "resistance": (r"[mMkK]?Ω", ("Resistance", "阻值", "电阻值")),
    "capacitance": (r"[pnumµμ]?F", ("Capacitance", "容值", "容量", "容值(电容量)")),
    "inductance": (r"[pnumµμ]?H", ("Inductance", "电感值", "电感量", "感值")),
}
_DIODE_TYPES = {
    "开关二极管": ("switching diode", "switch diode"),
    "肖特基二极管": ("schottky",), "稳压二极管": ("zener", "齐纳二极管"),
    "整流二极管": ("rectifier", "rectifying diode"), "快恢复二极管": ("fast recovery",),
    "高频二极管": ("high frequency diode",), "变容二极管": ("varactor",),
}


def _key(value: str) -> str:
    return re.sub(r"[\s()-]+", "", unicodedata.normalize("NFKC", value).lower())


def _normalize_spec(value: str) -> str:
    return re.sub(r"\s+", "", value).replace("+/-", "±").replace("μ", "µ").replace("KΩ", "kΩ")


def _finalize_name(name: str | None) -> str | None:
    if not name or len(name) > 4000:
        return None
    return name


def merge_catalog_description(description: str, catalog: dict) -> str:
    existing_lines = [line.strip() for line in (description or "").splitlines() if line.strip()]
    has_model = any(re.match(r"^(?:型号|model)\s*[：:]", line, re.I) for line in existing_lines)
    has_brand = any(re.match(r"^(?:品牌|brand|制造商|manufacturer)\s*[：:]", line, re.I) for line in existing_lines)
    has_source_url = any(re.match(r"^官方链接\s*[：:]", line) for line in existing_lines)
    existing_param_keys = {
        _key(_UNIT_SUFFIX.sub("", match[1].strip()))
        for line in existing_lines
        if (match := re.fullmatch(r"参数[：:·]([^：:]+)[：:].*", line))
    }
    additions: list[str] = []
    if catalog.get("match_model") and not has_model:
        additions.append(f"型号：{catalog['match_model']}")
    if catalog.get("match_brand") and not has_brand:
        additions.append(f"品牌：{catalog['match_brand']}")
    for key, value in (catalog.get("parameters") or {}).items():
        norm_key = _key(_UNIT_SUFFIX.sub("", str(key).strip()))
        if norm_key and norm_key not in existing_param_keys:
            existing_param_keys.add(norm_key)
            additions.append(f"参数：{key}：{value}")
    if catalog.get("source_url") and not has_source_url:
        additions.append(f"官方链接：{catalog['source_url']}")
    return "\n".join(filter(None, [(description or "").rstrip(), *additions]))


def suggest_component_name(category: str, package: str, description: str | None) -> str | None:
    category = category.lower()
    if any(term in category for term in ("rgb", "双色", "多色", "bicolor", "bi-color", "multicolor", "multi-color")):
        return None
    parameters: dict[str, list[str]] = {}
    notes = {}
    for line in (description or "").splitlines():
        if match := re.fullmatch(r"\s*参数[：:·]([^：:]+)[：:](.*)", line):
            label, value = match[1].strip(), match[2].strip()
            if (unit := _UNIT_SUFFIX.search(label)) and re.fullmatch(_NUMBER, value):
                value += unit[1]
            parameters.setdefault(_key(_UNIT_SUFFIX.sub("", label)), []).append(value)
        elif match := re.fullmatch(r"\s*(型号|model|品牌|brand|制造商|manufacturer|识别厂商|官方描述|商品名称)[：:](.*)", line, re.I):
            notes.setdefault(match[1].lower(), match[2].strip())

    def explicit(pattern: str, *aliases: str) -> str:
        values = {
            _normalize_spec(value)
            for alias in aliases for value in parameters.get(_key(alias), ()) if re.fullmatch(pattern, value)
        }
        return next(iter(values)) if len(values) == 1 else ""

    def in_title(pattern: str) -> str:
        title = notes.get("官方描述") or notes.get("商品名称") or ""
        values = {_normalize_spec(value) for value in re.findall(rf"(?:^|\s)({pattern})(?=\s|$)", title)}
        return next(iter(values)) if len(values) == 1 else ""

    if "led" in category or "发光二极管" in category:
        color = explicit(r"(?:[\u3400-\u9fff]+色|[A-Za-z -]+)", "Illumination Color", "Emitting Color", "发光颜色", "发光色")
        if color and color.isascii():
            color = _COLORS.get(_key(color), "")
        color = color or in_title(r"(?:红|黄|蓝|绿|白|橙|紫|翠绿|黄绿|暖白|冷白)色")
        forward = explicit(_VOLTS, "Voltage - Forward(Vf)", "Forward Voltage", "Forward Voltage(Vf)",
                           "正向压降", "正向压降(Vf)", "正向电压", "正向耐压")
        reverse = explicit(_VOLTS, "Reverse Voltage", "Reverse Voltage(Vr)", "Voltage - Reverse (Vr)",
                           "反向耐压", "反向电压", "反向电压(Vr)")
        if color and forward:
            pkg = package.strip()
            return _finalize_name(" ".join(filter(None, ("LED", color, forward, reverse, pkg if pkg != "-" else ""))))
        return None

    fet = "场效应" in category or "mosfet" in category
    diode = ("二极管" in category or "diode" in category) and not any(x in category for x in ("tvs", "esd"))
    if fet or diode:
        model = notes.get("型号") or notes.get("model")
        if not model:
            return None
        if fet:
            volts = explicit(_VOLTS, "Drain to Source Voltage", "VDS", "漏源耐压", "漏源电压")
            amps = explicit(_AMPS, "Current - Continuous Drain(Id)", "Continuous Drain Current", "连续漏极电流")
        else:
            volts = explicit(_VOLTS, "Voltage - DC Reverse(Vr)", "Voltage - DC Reverse (Vr) (Max)", "VRRM",
                             "Reverse Voltage", "Peak Reverse Voltage", "反向耐压", "反向电压", "直流反向耐压(Vr)")
            amps = explicit(_AMPS, "Current - Rectified", "Average Rectified Current", "Forward Current",
                            "Continuous Forward Current", "整流电流", "正向平均电流", "正向电流", "连续正向电流")
        diode_type = "二极管"
        if diode:
            for source in (category, notes.get("官方描述", "").lower(), notes.get("商品名称", "").lower()):
                subtype = next((label for label in _DIODE_TYPES if label in source), None)
                if not subtype:
                    subtype = next((label for label, aliases in _DIODE_TYPES.items()
                                    if any(alias in source for alias in aliases)), None)
                if subtype:
                    diode_type = subtype
                    break
        if diode_type == "开关二极管":
            title = notes.get("官方描述") or notes.get("商品名称") or ""
            if match := re.fullmatch(rf"{re.escape(model)}(?: ({_AMPS}))?(?: ({_VOLTS}))? 开关二极管", title, re.I):
                amps = amps or (_normalize_spec(match[1]) if match[1] else "")
                volts = volts or (_normalize_spec(match[2]) if match[2] else "")
            return _finalize_name(" ".join(filter(None, (model, amps, volts, diode_type))))
        return _finalize_name(" ".join(filter(None, (model, "场效应管" if fet else diode_type, volts, amps))))

    for label, english, kind in (("电阻", "resistor", "resistance"), ("电容", "capacitor", "capacitance"),
                                 ("电感", "inductor", "inductance")):
        if label in category or english in category:
            unit, aliases = _PASSIVES[kind]
            pattern = rf"{_NUMBER}\s*{unit}"
            primary = explicit(pattern, *aliases, "Value") or in_title(pattern)
            if not primary:
                return None
            precision = explicit(_TOLERANCE, "Tolerance", "精度", "容差", "误差", "阻值精度") or in_title(_TOLERANCE)
            voltage = explicit(_VOLTS, "Voltage Rating", "Voltage Rating (DC)", "Rated Voltage",
                               "Voltage-Supply(Max)", "耐压", "额定电压", "工作电压") or in_title(_VOLTS)
            brand = (
                notes.get("品牌") or notes.get("brand") or notes.get("制造商")
                or notes.get("manufacturer") or notes.get("识别厂商") or ""
            )
            chinese = "".join(re.findall(r"[\u3400-\u9fff]+", brand)) or _BRANDS.get(brand.lower(), "")
            return _finalize_name(
                " ".join(filter(None, (primary, precision, voltage, package.strip() if package.strip() != "-" else "", chinese)))
            )
    return None
