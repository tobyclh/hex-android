import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import static java.nio.charset.StandardCharsets.UTF_8;

import ly.anoma.hex.speech.VocabularySpelling;
import ly.anoma.hex.speech.WordReplacements;
import ly.anoma.hex.words.WordsLists;
import ly.anoma.hex.words.WordsMerge;
import ly.anoma.hex.words.WordsRead;
import ly.anoma.hex.words.WordsReader;

/** Replay one-line transcripts through Android's actual vocabulary import,
 * phrase substitutions and spelling normalization. All I/O stays local.
 * With --check each row is input TAB expected. Never print either on failure. */
public final class ReplayWords {
    public static void main(String[] args) throws Exception {
        boolean check = args.length == 2 && args[1].equals("--check");
        if (args.length != 1 && !check) throw new IllegalArgumentException("FILE.hexwords [--check]");
        Path path = Path.of(args[0]);
        if (Files.size(path) > WordsReader.MAX_BYTES) throw new IllegalArgumentException("oversized file");
        var incoming = WordsReader.INSTANCE.read(Files.readAllBytes(path));
        if (!(incoming instanceof WordsRead.Read data) || !data.getSkipped().isEmpty())
            throw new IllegalArgumentException("invalid or skipped entries");
        var merged = WordsMerge.INSTANCE.phone(new WordsLists(List.of(), List.of()), data, true, true,
            Set.of(), WordsMerge.PHONE_TERMS, WordsMerge.PHONE_REPLACEMENTS);
        var terms = merged.getAfter().getTerms();
        var rules = merged.getAfter().getReplacements();
        if (!merged.getNotApplied().isEmpty() || !merged.getClashes().isEmpty() ||
            !terms.equals(VocabularySpelling.INSTANCE.sanitize(terms)) ||
            !rules.equals(WordReplacements.INSTANCE.valid(rules)))
            throw new IllegalArgumentException("not all entries would be saved on Android");
        if (rules.stream().anyMatch(rule -> rule.getWrite().matches("(?s).*[\\r\\n\\t].*")))
            throw new IllegalArgumentException("this replay requires single-line replacements without tabs");
        int total = 0, changed = 0;
        var reader = new BufferedReader(new InputStreamReader(System.in, UTF_8));
        for (String line; (line = reader.readLine()) != null;) {
            total++;
            int tab = line.indexOf('\t');
            if (check && tab < 0) throw new IllegalArgumentException("no expected output at row " + total);
            String text = check ? line.substring(0, tab) : line;
            String replaced = WordReplacements.INSTANCE.apply(rules, text);
            String result = VocabularySpelling.INSTANCE.apply(terms, replaced);
            if (!result.equals(text)) changed++;
            if (check && !result.equals(line.substring(tab + 1)))
                throw new AssertionError("unexpected output at row " + total);
            if (!check) System.out.println(result);
        }
        if (check && total == 0) throw new IllegalArgumentException("no checks");
        System.err.printf("%d terms, %d rules, %d rows, %d changed%n", terms.size(), rules.size(), total, changed);
    }
}
