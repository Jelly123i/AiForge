package com.sec.alert.apimgr.service;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class SkillSanitizer {
    private static final Pattern SENSITIVE_ASSIGNMENT = Pattern.compile(
            "(?i)([\\\"']?([a-z0-9_-]*(?:token|key|secret|password|cookie|authorization|session)[a-z0-9_-]*)[\\\"']?\\s*[:=]\\s*)(?!\\$\\{)(\\\"(?:\\\\.|[^\\\"])*\\\"|'(?:\\\\.|[^'])*'|[^,;}&\\]\\r\\n]+)");
    private static final Pattern QUERY_PARAMETER = Pattern.compile("([?&])([^=&#]+)=([^&#]*)");

    public SanitizedPayload sanitize(Object value) {
        LinkedHashMap<String, String> environmentVariables = new LinkedHashMap<>();
        return new SanitizedPayload(sanitize(value, environmentVariables), environmentVariables);
    }

    private Object sanitize(Object value, LinkedHashMap<String, String> environmentVariables) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sanitized = new LinkedHashMap<>();
            map.forEach((key, item) -> {
                String fieldName = String.valueOf(key);
                sanitized.put(fieldName, isSensitive(fieldName)
                        ? placeholder(fieldName, environmentVariables)
                        : sanitize(item, environmentVariables));
            });
            return sanitized;
        }
        if (value instanceof Collection<?> collection) {
            List<Object> sanitized = new ArrayList<>();
            collection.forEach(item -> sanitized.add(sanitize(item, environmentVariables)));
            return sanitized;
        }
        if (value instanceof String text) return sanitizeText(text, environmentVariables);
        return value;
    }

    private String sanitizeText(String text, LinkedHashMap<String, String> environmentVariables) {
        Matcher queryMatcher = QUERY_PARAMETER.matcher(text);
        StringBuffer queryBuffer = new StringBuffer();
        while (queryMatcher.find()) {
            String name = queryMatcher.group(2);
            String replacement = isSensitive(name)
                    ? queryMatcher.group(1) + name + "=" + placeholder(name, environmentVariables)
                    : queryMatcher.group();
            queryMatcher.appendReplacement(queryBuffer, Matcher.quoteReplacement(replacement));
        }
        queryMatcher.appendTail(queryBuffer);

        Matcher assignmentMatcher = SENSITIVE_ASSIGNMENT.matcher(queryBuffer.toString());
        StringBuffer assignmentBuffer = new StringBuffer();
        while (assignmentMatcher.find()) {
            String rawValue = assignmentMatcher.group(3).trim();
            String replacement = placeholder(assignmentMatcher.group(2), environmentVariables);
            if (rawValue.length() > 1 && (rawValue.startsWith("\"") || rawValue.startsWith("'"))) {
                replacement = rawValue.substring(0, 1) + replacement + rawValue.substring(0, 1);
            }
            assignmentMatcher.appendReplacement(assignmentBuffer,
                    Matcher.quoteReplacement(assignmentMatcher.group(1) + replacement));
        }
        assignmentMatcher.appendTail(assignmentBuffer);
        return assignmentBuffer.toString();
    }

    private boolean isSensitive(String name) {
        String normalized = name.toLowerCase(Locale.ROOT);
        return normalized.equals("authorization") || normalized.contains("cookie") || normalized.contains("token")
                || normalized.contains("key") || normalized.contains("secret") || normalized.contains("password")
                || normalized.contains("session");
    }

    private String placeholder(String name, LinkedHashMap<String, String> environmentVariables) {
        String variableName = environmentVariableName(name);
        environmentVariables.putIfAbsent(variableName, name);
        return "${" + variableName + "}";
    }

    private String environmentVariableName(String name) {
        return name.replaceAll("([a-z0-9])([A-Z])", "$1_$2")
                .replaceAll("[^A-Za-z0-9]+", "_")
                .replaceAll("(^_+|_+$)", "")
                .toUpperCase(Locale.ROOT);
    }

    public record SanitizedPayload(Object value, Map<String, String> environmentVariables) {
        public SanitizedPayload {
            environmentVariables = Collections.unmodifiableMap(new LinkedHashMap<>(environmentVariables));
        }
    }
}
