package com.xkmxz.skyrail_on_call.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;
import javax.annotation.Nullable;

public record TrainGeneration(Map<String, Integer> packs, Map<String, Integer> groups) {
    public static final int MAX_WEIGHT = 1_000_000;

    public TrainGeneration {
        packs = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(packs));
        groups = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(groups));
    }

    public static boolean validPack(Object value) {
        return valid(value, id -> id.matches("[a-z][a-z_]{0,63}"), 1);
    }

    public static boolean validGroup(Object value) {
        return valid(value, com.xkmxz.skyrail_on_call.train.template.TrainTemplates::validSelection, -MAX_WEIGHT);
    }

    private static boolean valid(Object value, java.util.function.Predicate<String> validId, int min) {
        if (!(value instanceof String entry)) return false;
        int split = entry.indexOf('=');
        if (split < 1 || !validId.test(entry.substring(0, split))) return false;
        try {
            int weight = Integer.parseInt(entry.substring(split + 1));
            return weight != 0 && weight >= min && weight <= MAX_WEIGHT;
        } catch (NumberFormatException error) {
            return false;
        }
    }

    static Map<String, Integer> decode(List<? extends String> entries) {
        Map<String, Integer> values = new LinkedHashMap<>();
        for (String entry : entries) {
            int split = entry.indexOf('=');
            values.put(entry.substring(0, split), Integer.parseInt(entry.substring(split + 1)));
        }
        return values;
    }

    static List<String> encode(Map<String, Integer> weights) {
        return weights.entrySet().stream().map(entry -> entry.getKey() + "=" + entry.getValue()).toList();
    }

    public static String packOf(String id) {
        int split = id.indexOf(':');
        return split < 0 ? "" : id.substring(0, split);
    }

    private record Ticket(int weight, Map<String, Integer> members) {}

    private List<Ticket> tickets(Iterable<String> available) {
        Map<String, Map<String, Integer>> nested = new LinkedHashMap<>();
        List<Ticket> result = new ArrayList<>();
        for (String id : available) {
            Integer weight = groups.get(id);
            if (weight == null || weight < 1) continue;
            String pack = packOf(id);
            if (packs.containsKey(pack)) {
                nested.computeIfAbsent(pack, key -> new LinkedHashMap<>()).put(id, weight);
            } else {
                result.add(new Ticket(weight, Map.of(id, weight)));
            }
        }
        nested.forEach((pack, members) -> result.add(new Ticket(packs.get(pack), members)));
        return result;
    }

    public Map<String, Double> probabilities(Iterable<String> available) {
        List<Ticket> tickets = tickets(available);
        long total = total(tickets, Ticket::weight);
        Map<String, Double> result = new LinkedHashMap<>();
        for (Ticket ticket : tickets) {
            long subtotal = total(ticket.members.values(), value -> value);
            ticket.members.forEach((id, weight) ->
                result.put(id, (double) ticket.weight / total * weight / subtotal));
        }
        return result;
    }

    @Nullable
    public String sample(Iterable<String> available, Random random) {
        List<Ticket> tickets = tickets(available);
        if (tickets.isEmpty()) return null;
        Ticket ticket = draw(tickets, Ticket::weight, random);
        return draw(ticket.members.entrySet(), Map.Entry::getValue, random).getKey();
    }

    private static <T> long total(Iterable<T> values, Function<T, Integer> weight) {
        long total = 0;
        for (T value : values) total += weight.apply(value);
        return total;
    }

    private static <T> T draw(Iterable<T> values, Function<T, Integer> weight, Random random) {
        long choice = random.nextLong(total(values, weight));
        for (T value : values) {
            choice -= weight.apply(value);
            if (choice < 0) return value;
        }
        throw new IllegalStateException("Empty weighted draw");
    }
}
