using System.Text;
using System.Text.RegularExpressions;
using WindRay.Models;

namespace WindRay.Services;

public static partial class CountryDetector
{
    private static readonly string[] DummyInfoKeywords =
    [
        "notice", "balance", "expire", "traffic", "remaining", "data limit", "subscription",
        "حجم", "ترافیک", "انقضا", "مانده", "باقی مانده", "باقی‌مانده", "آپدیت", "اطلاعیه", "پشتیبانی", "تلگرام", "کانال"
    ];

    private static readonly (string Keyword, string Code)[] KeywordMap =
    [
        ("germany", "DE"), ("frankfurt", "DE"), ("falkenstein", "DE"), ("nuremberg", "DE"), ("berlin", "DE"), ("munich", "DE"), ("آلمان", "DE"), ("المان", "DE"),
        ("netherlands", "NL"), ("holland", "NL"), ("amsterdam", "NL"), ("rotterdam", "NL"), ("هلند", "NL"),
        ("finland", "FI"), ("helsinki", "FI"), ("فنلاند", "FI"),
        ("united states", "US"), ("usa", "US"), ("america", "US"), ("new york", "US"), ("los angeles", "US"), ("dallas", "US"), ("chicago", "US"), ("miami", "US"), ("seattle", "US"), ("ashburn", "US"), ("آمریکا", "US"), ("امریکا", "US"),
        ("united kingdom", "GB"), ("england", "GB"), ("britain", "GB"), ("london", "GB"), ("manchester", "GB"), ("انگلیس", "GB"), ("انگلستان", "GB"), ("بریتانیا", "GB"),
        ("france", "FR"), ("paris", "FR"), ("marseille", "FR"), ("strasbourg", "FR"), ("فرانسه", "FR"),
        ("turkey", "TR"), ("turkiye", "TR"), ("istanbul", "TR"), ("ankara", "TR"), ("izmir", "TR"), ("ترکیه", "TR"),
        ("spain", "ES"), ("madrid", "ES"), ("barcelona", "ES"), ("اسپانیا", "ES"),
        ("sweden", "SE"), ("stockholm", "SE"), ("سوئد", "SE"),
        ("switzerland", "CH"), ("zurich", "CH"), ("geneva", "CH"), ("سوئیس", "CH"),
        ("uae", "AE"), ("emirates", "AE"), ("dubai", "AE"), ("امارات", "AE"), ("دبی", "AE"),
        ("singapore", "SG"), ("سنگاپور", "SG"),
        ("japan", "JP"), ("tokyo", "JP"), ("osaka", "JP"), ("ژاپن", "JP"),
        ("canada", "CA"), ("toronto", "CA"), ("montreal", "CA"), ("vancouver", "CA"), ("کانادا", "CA"),
        ("austria", "AT"), ("vienna", "AT"), ("اتریش", "AT"),
        ("poland", "PL"), ("warsaw", "PL"), ("لهستان", "PL"),
        ("russia", "RU"), ("moscow", "RU"), ("petersburg", "RU"), ("روسیه", "RU"),
        ("italy", "IT"), ("milan", "IT"), ("rome", "IT"), ("ایتالیا", "IT"),
        ("hong kong", "HK"), ("hongkong", "HK"), ("هنگ کنگ", "HK"),
        ("korea", "KR"), ("seoul", "KR"), ("کره", "KR"),
        ("australia", "AU"), ("sydney", "AU"), ("melbourne", "AU"), ("استرالیا", "AU"),
        ("romania", "RO"), ("bucharest", "RO"), ("رومانی", "RO"),
        ("bulgaria", "BG"), ("sofia", "BG"), ("بلغارستان", "BG"),
        ("india", "IN"), ("mumbai", "IN"), ("هند", "IN"),
        ("estonia", "EE"), ("tallinn", "EE"), ("استونی", "EE"),
        ("latvia", "LV"), ("riga", "LV"), ("لتونی", "LV"),
        ("lithuania", "LT"), ("vilnius", "LT"), ("لیتوانی", "LT"),
        ("norway", "NO"), ("oslo", "NO"), ("نروژ", "NO"),
        ("denmark", "DK"), ("copenhagen", "DK"), ("دانمارک", "DK"),
        ("ireland", "IE"), ("dublin", "IE"), ("ایرلند", "IE"),
        ("belgium", "BE"), ("brussels", "BE"), ("بلژیک", "BE"),
        ("czech", "CZ"), ("prague", "CZ"), ("چک", "CZ"),
        ("ukraine", "UA"), ("kyiv", "UA"), ("اوکراین", "UA"),
        ("hungary", "HU"), ("budapest", "HU"), ("مجارستان", "HU"),
        ("greece", "GR"), ("athens", "GR"), ("یونان", "GR"),
        ("portugal", "PT"), ("lisbon", "PT"), ("پرتغال", "PT"),
        ("brazil", "BR"), ("برازيل", "BR"), ("برزیل", "BR"),
        ("kazakhstan", "KZ"), ("قزاقستان", "KZ"),
        ("azerbaijan", "AZ"), ("baku", "AZ"), ("آذربایجان", "AZ"),
        ("armenia", "AM"), ("yerevan", "AM"), ("ارمنستان", "AM"),
        ("iraq", "IQ"), ("عراق", "IQ"),
        ("qatar", "QA"), ("doha", "QA"), ("قطر", "QA"),
        ("bahrain", "BH"), ("بحرین", "BH"),
        ("kuwait", "KW"), ("کویت", "KW"),
        ("oman", "OM"), ("عمان", "OM"),
        ("saudi", "SA"), ("riyadh", "SA"), ("عربستان", "SA"),
        ("cyprus", "CY"), ("قبرس", "CY"),
        ("iran", "IR"), ("tehran", "IR"), ("shiraz", "IR"), ("tabriz", "IR"), ("mashhad", "IR"), ("isfahan", "IR"), ("ایران", "IR")
    ];

    private static readonly Dictionary<string, string> IsoTokenMap = new(StringComparer.OrdinalIgnoreCase)
    {
        ["IR"] = "IR", ["IRN"] = "IR",
        ["TR"] = "TR", ["TUR"] = "TR",
        ["DE"] = "DE", ["GER"] = "DE", ["DEU"] = "DE",
        ["NL"] = "NL", ["NLD"] = "NL",
        ["FI"] = "FI", ["FIN"] = "FI",
        ["US"] = "US", ["USA"] = "US",
        ["UK"] = "GB", ["GB"] = "GB", ["GBR"] = "GB", ["ENG"] = "GB",
        ["FR"] = "FR", ["FRA"] = "FR",
        ["ES"] = "ES", ["ESP"] = "ES",
        ["SE"] = "SE", ["SWE"] = "SE",
        ["CH"] = "CH", ["CHE"] = "CH",
        ["AE"] = "AE", ["ARE"] = "AE",
        ["SG"] = "SG", ["SGP"] = "SG",
        ["JP"] = "JP", ["JPN"] = "JP",
        ["CA"] = "CA", ["CAN"] = "CA",
        ["AT"] = "AT", ["AUT"] = "AT",
        ["PL"] = "PL", ["POL"] = "PL",
        ["RU"] = "RU", ["RUS"] = "RU",
        ["IT"] = "IT", ["ITA"] = "IT",
        ["RO"] = "RO", ["BG"] = "BG", ["EE"] = "EE", ["LV"] = "LV", ["LT"] = "LT",
        ["NO"] = "NO", ["NOR"] = "NO", ["DK"] = "DK", ["IE"] = "IE", ["BE"] = "BE",
        ["CZ"] = "CZ", ["HK"] = "HK", ["KR"] = "KR", ["AU"] = "AU", ["AUS"] = "AU",
        ["UA"] = "UA", ["HU"] = "HU", ["GR"] = "GR", ["PT"] = "PT", ["BR"] = "BR",
        ["KZ"] = "KZ", ["AZ"] = "AZ", ["AM"] = "AM", ["IN"] = "IN", ["IND"] = "IN",
        ["IQ"] = "IQ", ["QA"] = "QA", ["BH"] = "BH", ["KW"] = "KW", ["OM"] = "OM", ["SA"] = "SA", ["CY"] = "CY"
    };

    private static readonly Dictionary<string, (string Fa, string En)> CountryNames = new(StringComparer.OrdinalIgnoreCase)
    {
        ["DE"] = ("آلمان", "Germany"),
        ["NL"] = ("هلند", "Netherlands"),
        ["FI"] = ("فنلاند", "Finland"),
        ["US"] = ("آمریکا", "United States"),
        ["GB"] = ("انگلیس", "United Kingdom"),
        ["FR"] = ("فرانسه", "France"),
        ["TR"] = ("ترکیه", "Turkey"),
        ["ES"] = ("اسپانیا", "Spain"),
        ["SE"] = ("سوئد", "Sweden"),
        ["CH"] = ("سوئیس", "Switzerland"),
        ["AE"] = ("امارات", "United Arab Emirates"),
        ["SG"] = ("سنگاپور", "Singapore"),
        ["JP"] = ("ژاپن", "Japan"),
        ["CA"] = ("کانادا", "Canada"),
        ["AT"] = ("اتریش", "Austria"),
        ["PL"] = ("لهستان", "Poland"),
        ["RU"] = ("روسیه", "Russia"),
        ["IT"] = ("ایتالیا", "Italy"),
        ["HK"] = ("هنگ‌کنگ", "Hong Kong"),
        ["KR"] = ("کره جنوبی", "South Korea"),
        ["AU"] = ("استرالیا", "Australia"),
        ["RO"] = ("رومانی", "Romania"),
        ["BG"] = ("بلغارستان", "Bulgaria"),
        ["IN"] = ("هند", "India"),
        ["EE"] = ("استونی", "Estonia"),
        ["LV"] = ("لتونی", "Latvia"),
        ["LT"] = ("لیتوانی", "Lithuania"),
        ["NO"] = ("نروژ", "Norway"),
        ["DK"] = ("دانمارک", "Denmark"),
        ["IE"] = ("ایرلند", "Ireland"),
        ["BE"] = ("بلژیک", "Belgium"),
        ["CZ"] = ("جمهوری چک", "Czechia"),
        ["UA"] = ("اوکراین", "Ukraine"),
        ["HU"] = ("مجارستان", "Hungary"),
        ["GR"] = ("یونان", "Greece"),
        ["PT"] = ("پرتغال", "Portugal"),
        ["BR"] = ("برزیل", "Brazil"),
        ["KZ"] = ("قزاقستان", "Kazakhstan"),
        ["AZ"] = ("آذربایجان", "Azerbaijan"),
        ["AM"] = ("ارمنستان", "Armenia"),
        ["IQ"] = ("عراق", "Iraq"),
        ["QA"] = ("قطر", "Qatar"),
        ["BH"] = ("بحرین", "Bahrain"),
        ["KW"] = ("کویت", "Kuwait"),
        ["OM"] = ("عمان", "Oman"),
        ["SA"] = ("عربستان", "Saudi Arabia"),
        ["CY"] = ("قبرس", "Cyprus"),
        ["IR"] = ("ایران", "Iran"),
        ["GL"] = ("سرور اختصاصی", "Global Server")
    };

    /// <summary>
    /// Detects PasarGuard / Marzban non-connectable dummy status lines (USER, BALANCE, NOTICE, EXPIRE, etc.)
    /// so they never appear as bogus servers in the VPN location list.
    /// </summary>
    public static bool IsDummyInfoProfile(string rawRemark, string host = "", int port = 443)
    {
        if (!string.IsNullOrWhiteSpace(host))
        {
            string h = host.Trim().ToLowerInvariant();
            if (h is "127.0.0.1" or "0.0.0.0" or "localhost" or "::1" || port <= 1)
                return true;
        }

        if (string.IsNullOrWhiteSpace(rawRemark))
            return false;

        if (rawRemark.Contains("🆘") || rawRemark.Contains("⏳") || rawRemark.Contains("⌛") ||
            rawRemark.Contains("✅") || rawRemark.Contains("📅") || rawRemark.Contains("📢"))
            return true;

        string norm = rawRemark.Normalize(NormalizationForm.FormKD).ToLowerInvariant();
        if (DummyInfoKeywords.Any(norm.Contains))
            return true;

        if (UserWordRegex().IsMatch(norm))
            return true;

        return false;
    }

    public static (string CountryCode, string CleanName) DetectAndClean(string rawRemark, string host)
    {
        string detectedCode = "";
        var sb = new StringBuilder();

        if (!string.IsNullOrWhiteSpace(rawRemark))
        {
            for (int i = 0; i < rawRemark.Length; i++)
            {
                if (i + 3 < rawRemark.Length &&
                    rawRemark[i] == '\uD83C' && rawRemark[i + 1] >= '\uDDE6' && rawRemark[i + 1] <= '\uDDFF' &&
                    rawRemark[i + 2] == '\uD83C' && rawRemark[i + 3] >= '\uDDE6' && rawRemark[i + 3] <= '\uDDFF')
                {
                    char c1 = (char)('A' + (rawRemark[i + 1] - '\uDDE6'));
                    char c2 = (char)('A' + (rawRemark[i + 3] - '\uDDE6'));
                    string flagIso = $"{c1}{c2}";
                    if (flagIso == "UK") flagIso = "GB";
                    if (string.IsNullOrEmpty(detectedCode))
                        detectedCode = flagIso;
                    i += 3;
                    continue;
                }
                sb.Append(rawRemark[i]);
            }
        }

        string cleaned = sb.ToString().Trim(' ', '-', '_', '|', '•');
        string normRemark = cleaned.Normalize(NormalizationForm.FormKD).ToLowerInvariant();

        // 1. Match full country/city keywords strictly against REMARK FIRST
        if (string.IsNullOrEmpty(detectedCode))
        {
            foreach (var (kw, code) in KeywordMap)
            {
                if (normRemark.Contains(kw))
                {
                    detectedCode = code;
                    break;
                }
            }
        }

        // 2. Match explicit 2- or 3-letter ISO codes in remark (e.g. "IR-01", "USA", "TR_1", "[DE]", "GBR")
        if (string.IsNullOrEmpty(detectedCode))
        {
            foreach (Match m in IsoCodeRegex().Matches(cleaned.Normalize(NormalizationForm.FormKD)))
            {
                string tok = m.Groups[1].Value.ToUpperInvariant();
                if (IsoTokenMap.TryGetValue(tok, out var mapped))
                {
                    detectedCode = mapped;
                    break;
                }
            }
        }

        // 3. Fallback to host ONLY if remark gave no country
        if (string.IsNullOrEmpty(detectedCode) && !string.IsNullOrWhiteSpace(host))
        {
            string normHost = host.ToLowerInvariant();
            foreach (var (kw, code) in KeywordMap)
            {
                if (normHost.Contains(kw))
                {
                    detectedCode = code;
                    break;
                }
            }

            if (string.IsNullOrEmpty(detectedCode))
            {
                string firstLabel = normHost.Split('.')[0];
                string lettersOnly = new string(firstLabel.TakeWhile(char.IsLetter).ToArray()).ToUpperInvariant();
                if (IsoTokenMap.TryGetValue(lettersOnly, out var hostIso))
                    detectedCode = hostIso;
            }
        }

        if (string.IsNullOrEmpty(detectedCode))
            detectedCode = "GL";

        string codeUpper = detectedCode.ToUpperInvariant();
        return (codeUpper, GetCountryName(codeUpper, "en"));
    }

    public static string GetCountryName(string code, string lang = "en")
    {
        if (string.IsNullOrWhiteSpace(code))
            return string.Equals(lang, "fa", StringComparison.OrdinalIgnoreCase) ? "سرور اختصاصی" : "Global Server";

        if (CountryNames.TryGetValue(code.Trim(), out var pair))
            return string.Equals(lang, "fa", StringComparison.OrdinalIgnoreCase) ? pair.Fa : pair.En;

        return code.ToUpperInvariant();
    }

    /// <summary>
    /// Applies admin-defined custom names & country flags from api.itcenter.blog first,
    /// and falls back to clean numbered Country Names for any unnamed or external servers.
    /// </summary>
    public static void ApplyCleanCountryNames(IList<ServerProfile> profiles, string lang)
    {
        bool isFa = string.Equals(lang, "fa", StringComparison.OrdinalIgnoreCase);

        foreach (var p in profiles)
        {
            if (!string.IsNullOrWhiteSpace(p.AdminCountryCode))
                p.CountryCode = p.AdminCountryCode.Trim().ToUpperInvariant();
        }

        static string GetAdminName(ServerProfile p, bool fa)
        {
            string primary = fa ? p.CustomNameFa : p.CustomNameEn;
            string secondary = fa ? p.CustomNameEn : p.CustomNameFa;
            return !string.IsNullOrWhiteSpace(primary) ? primary.Trim() : (secondary?.Trim() ?? "");
        }

        var totals = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);
        foreach (var p in profiles)
        {
            if (!string.IsNullOrWhiteSpace(GetAdminName(p, isFa)))
                continue;
            string c = string.IsNullOrWhiteSpace(p.CountryCode) ? "GL" : p.CountryCode.ToUpperInvariant();
            totals[c] = totals.GetValueOrDefault(c) + 1;
        }

        var seen = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);

        foreach (var p in profiles)
        {
            string custom = GetAdminName(p, isFa);
            if (!string.IsNullOrWhiteSpace(custom))
            {
                p.Name = isFa ? UiDigitLocalizer.SmartTitleDigits(custom) : custom;
                continue;
            }

            string c = string.IsNullOrWhiteSpace(p.CountryCode) ? "GL" : p.CountryCode.ToUpperInvariant();
            int idx = seen.GetValueOrDefault(c) + 1;
            seen[c] = idx;

            string baseName = GetCountryName(c, lang);
            if (totals.GetValueOrDefault(c) > 1)
            {
                string numStr = isFa ? ToPersianDigits(idx) : idx.ToString();
                p.Name = $"{baseName} {numStr}";
            }
            else
            {
                p.Name = baseName;
            }
        }
    }

    private static string ToPersianDigits(int n)
    {
        var s = n.ToString();
        var chars = s.Select(ch => ch is >= '0' and <= '9' ? (char)('۰' + (ch - '0')) : ch).ToArray();
        return new string(chars);
    }

    [GeneratedRegex(@"(?:^|[\s\[\(\|\-_])([A-Za-z]{2,3})(?:[\-\s_0-9\]\)\|]|$)")]
    private static partial Regex IsoCodeRegex();

    [GeneratedRegex(@"(?:^|[^a-z0-9])user(?:[^a-z0-9]|$)")]
    private static partial Regex UserWordRegex();
}
