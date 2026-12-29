package com.banking.systemdesign.autocomplete;

import com.banking.dto.AutocompleteSuggestion;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Build one index per search scope. Whole names take precedence over word matches. */
public class BankingTrie {
    private final TrieNode names = new TrieNode();
    private final TrieNode aliases = new TrieNode();

    public void indexName(String name, AutocompleteSuggestion suggestion) {
        String normalized = name.strip().replaceAll("\\s+", " ");
        insert(names, normalized, suggestion);
        for (String word : normalized.split("[^\\p{L}\\p{N}]+")) {
            if (!word.equals(normalized)) insert(aliases, word, suggestion);
        }
    }

    public void insert(String term, AutocompleteSuggestion suggestion) {
        insert(aliases, term, suggestion);
    }

    private void insert(TrieNode node, String term, AutocompleteSuggestion suggestion) {
        if (term == null || term.isBlank()) return;
        for (char c : term.toLowerCase(Locale.ROOT).toCharArray()) {
            node = node.children.computeIfAbsent(c, ignored -> new TrieNode());
        }
        node.suggestions.add(suggestion);
    }

    public List<AutocompleteSuggestion> searchPrefix(String prefix, int limit) {
        if (prefix == null || prefix.isBlank()) return List.of();
        int max = limit > 0 ? limit : 5;
        String query = prefix.toLowerCase(Locale.ROOT);
        // The same object may be indexed under multiple words and an identifier.
        Set<AutocompleteSuggestion> results = new LinkedHashSet<>();
        collect(find(names, query), results, max);
        if (results.size() < max) collect(find(aliases, query), results, max);
        return List.copyOf(results);
    }

    private TrieNode find(TrieNode node, String query) {
        for (char c : query.toCharArray()) {
            node = node.children.get(c);
            if (node == null) break;
        }
        return node;
    }

    private void collect(TrieNode node, Set<AutocompleteSuggestion> results, int limit) {
        if (node == null) return;
        for (var suggestion : node.suggestions) {
            results.add(suggestion);
            if (results.size() >= limit) return;
        }
        for (var child : node.children.values()) {
            collect(child, results, limit);
            if (results.size() >= limit) return;
        }
    }

    private static class TrieNode {
        final Map<Character, TrieNode> children = new TreeMap<>();
        final List<AutocompleteSuggestion> suggestions = new ArrayList<>();
    }
}
