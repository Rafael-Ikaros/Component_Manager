using ComponentVault.WinUI.Models;

namespace ComponentVault.WinUI.Services.BatchInbound;

/// <summary>Maps catalogue category/package metadata to the server-managed warehouse leaf.</summary>
public static class BatchInboundLocationResolver
{
    private static readonly (string Key, string[] Aliases)[] Types =
    [
        ("resistor", ["电阻", "resistor"]),
        ("capacitor", ["电容", "capacitor"]),
        ("inductor", ["电感", "inductor"]),
        ("diode", ["二极管", "diode"]),
        ("transistor", ["晶体管", "transistor", "mosfet", "三极管"]),
        ("ic", ["集成电路", "芯片", "integrated circuit", "ic"]),
        ("connector", ["连接器", "connector", "插座", "端子", "排针", "排母"]),
        ("sensor", ["传感器", "sensor"]),
        ("switch", ["开关", "switch"]),
        ("power", ["电源管理", "稳压", "power management"]),
        ("protection", ["保护器件", "保护", "保险丝", "protection"]),
        ("other", ["其他元件", "其他", "other", "miscellaneous"]),
    ];

    public static string? Resolve(string? category, string? packageName, IEnumerable<StorageLocationRecord> locations)
    {
        var categoryText = Normalize(category);
        var packageText = Normalize(packageName);
        if (categoryText.Length == 0 || packageText.Length == 0) return null;

        var categoryKey = ResolveTypeKey(categoryText);
        foreach (var location in locations)
        {
            if (location.Deleted) continue;
            var separator = location.Name.IndexOf('/');
            if (separator < 0) continue;
            var typeName = Normalize(location.Name[..separator]);
            var package = Normalize(location.Name[(separator + 1)..]);
            if (!package.Equals(packageText, StringComparison.OrdinalIgnoreCase)) continue;

            var locationTypeKey = ResolveTypeKey(typeName);
            var typeMatches = categoryKey is not null
                ? string.Equals(categoryKey, locationTypeKey, StringComparison.Ordinal)
                : typeName.Equals(categoryText, StringComparison.OrdinalIgnoreCase)
                    || typeName.Contains(categoryText, StringComparison.OrdinalIgnoreCase)
                    || categoryText.Contains(typeName, StringComparison.OrdinalIgnoreCase);
            if (typeMatches) return location.Id;
        }
        return null;
    }

    public static string MissingLocationReason(string? category, string? packageName)
    {
        var categoryText = string.IsNullOrWhiteSpace(category) ? "未识别分类" : category.Trim();
        var packageText = string.IsNullOrWhiteSpace(packageName) ? "未识别封装" : packageName.Trim();
        return $"仓库树中没有匹配的“{categoryText} / {packageText}”二级库位。请先到设置的仓库树中创建对应元件种类和封装，再重新查询。";
    }

    private static string? ResolveTypeKey(string value)
    {
        foreach (var (key, aliases) in Types)
            if (aliases.Any(alias => value.Contains(Normalize(alias), StringComparison.OrdinalIgnoreCase)))
                return key;
        return null;
    }

    private static string Normalize(string? value) => string.IsNullOrWhiteSpace(value)
        ? string.Empty
        : string.Concat(value.Trim().Where(character => !char.IsWhiteSpace(character))).ToUpperInvariant();
}
