// Run from the project root using a complete JDK 21:
//   java scripts/ExportLocaleData.java dates    updates src/main/resources/locale/english-regions.tsv (Unicode CLDR data)
//   java scripts/ExportLocaleData.java rules <folder>    writes collation.tsv; Gradle runs this for every build, because
//   the rules are OpenJDK text and are not kept in this repository.
// Only public API results are exported. No module descriptors, executable code or native libraries.
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Collator;
import java.text.DecimalFormatSymbols;
import java.text.RuleBasedCollator;
import java.time.Month;
import java.time.chrono.IsoChronology;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.TextStyle;
import java.util.*;

class ExportLocaleData {
    static Path output = Path.of("src/main/resources/locale");
    static final List<String> SKELETONS = List.of("yMMMEd", "yMMMd", "MMMEd", "MMMd");

    static void export(String file, String header, Map<String, SortedSet<String>> rows) throws Exception {
        var lines = new ArrayList<String>();
        lines.add("# JDK 21 · scripts/ExportLocaleData.java · " + header);
        rows.forEach((value, labels) -> lines.add(String.join(" ", labels) + "\t" + value));
        Files.writeString(output.resolve(file), String.join("\n", lines) + "\n");
    }

    public static void main(String[] args) throws Exception {
        if (Runtime.version().feature() != 21 || ModuleLayer.boot().findModule("jdk.localedata").isEmpty())
            throw new IllegalStateException("Use a full JDK 21 with jdk.localedata.");
        var dates = new TreeMap<String, SortedSet<String>>();
        for (String country : Locale.getISOCountries()) {
            var locale = Locale.forLanguageTag("en-" + country);
            var fields = new ArrayList<String>();
            for (String key : SKELETONS)
                fields.add(DateTimeFormatterBuilder.getLocalizedDateTimePattern(key, IsoChronology.INSTANCE, locale));
            fields.add(Integer.toString(DecimalFormatSymbols.getInstance(locale).getGroupingSeparator()));
            for (Month month : Month.values()) fields.add(month.getDisplayName(TextStyle.SHORT, locale));
            dates.computeIfAbsent(String.join("\t", fields), k -> new TreeSet<>()).add(country);
        }
        var tailoring = new TreeMap<String, SortedSet<String>>();
        var root = ((RuleBasedCollator) Collator.getInstance(Locale.ROOT)).getRules();
        for (Locale locale : Collator.getAvailableLocales()) {
            String rules = ((RuleBasedCollator) Collator.getInstance(locale)).getRules();
            if (rules.equals(root)) continue;
            if (!rules.startsWith(root)) throw new IllegalStateException("Unexpected rule base: " + locale);
            String suffix = rules.substring(root.length());
            if (suffix.chars().anyMatch(c -> c == '\t' || c == '\n' || c == '\r'))
                throw new IllegalStateException("Invalid TSV field: " + locale);
            tailoring.computeIfAbsent(suffix, k -> new TreeSet<>()).add(locale.toLanguageTag());
        }
        boolean rules = args.length == 2 && args[0].equals("rules");
        if (!rules && !(args.length == 1 && args[0].equals("dates"))) throw new IllegalArgumentException("dates | rules <folder>");
        if (rules) output = Path.of(args[1]);
        Files.createDirectories(output);
        if (!rules) export("english-regions.tsv", "regions / yMMMEd / yMMMd / MMMEd / MMMd / grouping code point / months", dates);
        else export("collation.tsv", "locales / rule suffix after Locale.ROOT", tailoring);
    }
}
