package com.sec.alert.apimgr.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sec.alert.apimgr.entity.AutomationRunEntity;
import com.sec.alert.core.common.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class SkillGenerationService {
    private static final List<String> REQUIRED_PATHS = List.of(
            "SKILL.md", "agents/openai.yaml", "scripts/invoke.py", "references/api-flow.md", ".env.example");

    private final ApiExecutionService executionService;
    private final AutomationRunService automationRunService;
    private final ObjectMapper objectMapper;
    private final SkillSanitizer sanitizer;

    public GeneratedSkillPackage generateFromDebug(Long executionId, String name, String description, String operator) {
        if (executionId == null) throw new BusinessException(400, "Execution ID is required");
        return generate("MANUAL_DEBUG", executionId, name, description, operator, executionService.getExecutionTrace(executionId));
    }

    public GeneratedSkillPackage generateFromAutomation(Long runId, String name, String description, String operator) {
        if (runId == null) throw new BusinessException(400, "Run ID is required");
        AutomationRunEntity run = automationRunService.getById(runId);
        if (run == null) throw new BusinessException(404, "Automation run does not exist");
        if (!List.of("PASSED", "FAILED").contains(run.getRunStatus())) {
            throw new BusinessException(400, "Only completed automation runs can generate Skills");
        }
        return generate("AUTOMATION_RUN", runId, name, description, operator, readReport(run.getReportJson()));
    }

    private GeneratedSkillPackage generate(String sourceType, Long sourceId, String name, String description,
                                           String operator, Object source) {
        SkillSanitizer.SanitizedPayload sanitized = sanitizer.sanitize(source);
        Map<String, Object> payload = asMap(sanitized.value());
        if (payload.isEmpty()) throw new BusinessException(400, "Skill source does not contain replayable REST data");
        if ("AUTOMATION_RUN".equals(sourceType) && !hasReplayableAutomationStep(payload)) {
            throw new BusinessException(400, "Automation run does not contain replayable REST steps");
        }
        String safeName = requireText(name, "Skill name is required");
        String safeDescription = description == null ? "" : String.valueOf(sanitizer.sanitize(description).value());
        Map<String, String> files = new LinkedHashMap<>();
        files.put("SKILL.md", renderSkill(safeName, safeDescription, sourceType, sanitized.environmentVariables()));
        files.put("agents/openai.yaml", renderAgentYaml(safeName, safeDescription));
        files.put("scripts/invoke.py", renderInvoke(sourceType, payload));
        files.put("references/api-flow.md", renderApiFlow(sourceType, sourceId, payload, sanitized.environmentVariables()));
        files.put(".env.example", renderEnvironment(sanitized.environmentVariables()));
        return new GeneratedSkillPackage(safeName, safeDescription, sourceType, sourceId, "REST", files,
                sanitized.environmentVariables(), operator == null ? "" : operator);
    }

    private Map<String, Object> readReport(String reportJson) {
        if (reportJson == null || reportJson.isBlank()) throw new BusinessException(400, "Automation run has no report");
        try {
            return objectMapper.readValue(reportJson, new TypeReference<>() {});
        } catch (Exception exception) {
            throw new BusinessException(400, "Automation run report is invalid");
        }
    }

    private String renderSkill(String name, String description, String sourceType, Map<String, String> variables) {
        String variablesText = variables.isEmpty() ? "- No environment variables are required." : variables.keySet().stream()
                .map(variable -> "- Set `" + variable + "` before replay.").reduce("", (left, right) -> left + right + "\n");
        return "# " + name + "\n\n"
                + "## Trigger\nUse this Skill when you need to replay the recorded REST " + sourceType.toLowerCase() + " flow.\n\n"
                + "## Replay sequence\n1. Copy `.env.example` to your environment and set the required values.\n"
                + "2. Run `python scripts/invoke.py`.\n"
                + "3. Follow automation steps in their recorded order when present.\n\n"
                + "## Environment variables\n" + variablesText + "\n"
                + "## Validation\nConfirm the HTTP status and recorded assertions in `references/api-flow.md`.\n"
                + (description.isBlank() ? "" : "\n" + description + "\n");
    }

    private String renderAgentYaml(String name, String description) {
        return "display_name: \"" + yamlValue(name) + "\"\n"
                + "short_description: \"" + yamlValue(description.isBlank() ? "Replay a recorded REST API flow" : description) + "\"\n"
                + "default_prompt: \"Replay " + yamlValue(name) + " and validate the recorded assertions.\"\n";
    }

    private String renderInvoke(String sourceType, Map<String, Object> payload) {
        Map<String, Object> flow = new LinkedHashMap<>();
        flow.put("sourceType", sourceType);
        if ("AUTOMATION_RUN".equals(sourceType)) {
            flow.put("steps", automationReplayableSteps(payload));
        } else {
            flow.put("request", payload.get("request"));
            flow.put("assertions", payload.getOrDefault("assertions", List.of()));
        }
        String flowJson = writeJson(flow);
        return "import json\nimport os\nimport re\nimport time\nimport urllib.error\nimport urllib.request\n\n"
                + "FLOW = json.loads(" + writeJson(flowJson) + ")\n\n"
                + "def resolve(value):\n"
                + "    if isinstance(value, dict):\n        return {key: resolve(item) for key, item in value.items()}\n"
                + "    if isinstance(value, list):\n        return [resolve(item) for item in value]\n"
                + "    if isinstance(value, str):\n"
                + "        return re.sub(r'\\$\\{([A-Z0-9_]+)\\}', lambda match: os.environ[match.group(1)], value)\n"
                + "    return value\n\n"
                + "def execute_request(request):\n"
                + "    request = resolve(request)\n    body = request.get('body')\n"
                + "    data = None if body is None else (body.encode() if isinstance(body, str) else json.dumps(body).encode())\n"
                + "    headers = {name: ', '.join(value) if isinstance(value, list) else str(value)\n"
                + "               for name, value in (request.get('headers') or {}).items()}\n"
                + "    call = urllib.request.Request(request['url'], data=data, headers=headers, method=request.get('method', 'GET'))\n"
                + "    started = time.monotonic()\n"
                + "    try:\n        with urllib.request.urlopen(call) as response:\n"
                + "            return response.status, response.read().decode(), dict(response.headers.items()), int((time.monotonic() - started) * 1000)\n"
                + "    except urllib.error.HTTPError as error:\n"
                + "        return error.code, error.read().decode(), dict(error.headers.items()), int((time.monotonic() - started) * 1000)\n\n"
                + "def value_at(body, expression):\n"
                + "    value = json.loads(body)\n    for part in (expression or '$').removeprefix('$.').split('.'):\n"
                + "        if not part or part == '$':\n            continue\n"
                + "        value = value[int(part)] if isinstance(value, list) else value[part]\n"
                + "    return value\n\n"
                + "def matches(assertion, status, body, headers, duration_ms):\n"
                + "    if assertion.get('expected') is None or str(assertion.get('source', '')).upper() not in ('STATUS', 'BODY', 'HEADER', 'TIME'):\n"
                + "        return True\n"
                + "    source = str(assertion.get('source')).upper()\n"
                + "    if source == 'BODY':\n        actual = value_at(body, assertion.get('expression'))\n"
                + "    elif source == 'HEADER':\n"
                + "        name = str(assertion.get('expression', '')).lower()\n        actual = next((value for key, value in headers.items() if key.lower() == name), None)\n"
                + "    elif source == 'TIME':\n        actual = duration_ms\n"
                + "    else:\n        actual = status\n"
                + "    operator = str(assertion.get('operator', 'EQUALS')).upper()\n    expected = assertion.get('expected')\n"
                + "    if operator == 'STATUS_RANGE':\n        return str(expected).lower() == '2xx' and 200 <= int(status) < 300\n"
                + "    if operator == 'EXISTS':\n        return actual is not None\n"
                + "    if operator == 'CONTAINS':\n        return str(expected) in str(actual)\n"
                + "    if operator in ('LESS_THAN', 'GREATER_THAN', 'LESS_THAN_OR_EQUALS', 'GREATER_THAN_OR_EQUALS'):\n"
                + "        left, right = float(actual), float(expected)\n"
                + "        return {'LESS_THAN': left < right, 'GREATER_THAN': left > right, 'LESS_THAN_OR_EQUALS': left <= right, 'GREATER_THAN_OR_EQUALS': left >= right}[operator]\n"
                + "    return str(actual) != str(expected) if operator == 'NOT_EQUALS' else str(actual) == str(expected)\n\n"
                + "def check_assertions(assertions, status, body, headers, duration_ms):\n"
                + "    failures = []\n    for assertion in assertions or []:\n"
                + "        try:\n            passed = matches(assertion, status, body, headers, duration_ms)\n"
                + "        except (KeyError, TypeError, ValueError, json.JSONDecodeError):\n            passed = False\n"
                + "        if not passed:\n            failures.append(assertion)\n"
                + "    return failures\n\n"
                + "def main():\n"
                + "    steps = FLOW.get('steps') or [FLOW]\n    failed = False\n"
                + "    for index, step in enumerate(steps, start=1):\n"
                + "        request = step.get('request') if isinstance(step, dict) else step\n"
                + "        status, body, headers, duration_ms = execute_request(request)\n        print(f'step {index}: {status}')\n        print(body)\n"
                + "        failures = check_assertions(step.get('assertions'), status, body, headers, duration_ms)\n"
                + "        if failures:\n            failed = True\n            print(f'step {index}: {len(failures)} assertion(s) failed')\n"
                + "    if failed:\n        raise SystemExit(1)\n\n"
                + "if __name__ == '__main__':\n    main()\n";
    }

    private List<Object> automationSteps(Map<String, Object> payload) {
        Object values = payload.get("stepResults");
        if (!(values instanceof List<?> steps)) return List.of();
        return new ArrayList<>(steps);
    }

    private boolean hasReplayableAutomationStep(Map<String, Object> payload) {
        return !automationReplayableSteps(payload).isEmpty();
    }

    private List<Object> automationReplayableSteps(Map<String, Object> payload) {
        List<Object> replayable = new ArrayList<>();
        for (Object item : automationSteps(payload)) {
            Map<String, Object> request = asMap(asMap(item).get("request"));
            if (request.get("url") != null && !String.valueOf(request.get("url")).isBlank()) replayable.add(item);
        }
        return replayable;
    }

    private String renderApiFlow(String sourceType, Long sourceId, Map<String, Object> payload,
                                 Map<String, String> variables) {
        return "# API flow\n\n"
                + "- Source: " + sourceType + " #" + sourceId + "\n"
                + "- Protocol: REST\n\n"
                + "## Sanitized request and response samples\n```json\n" + writeJson(payload) + "\n```\n\n"
                + "## Variables\n```json\n" + writeJson(variables) + "\n```\n\n"
                + "## Operations\n```json\n" + writeJson(nestedItems(payload, "operationResults")) + "\n```\n\n"
                + "## Assertions\n```json\n" + writeJson(nestedItems(payload, "assertions")) + "\n```\n\n"
                + "## Failure details\n```json\n" + writeJson(failureDetails(payload)) + "\n```\n";
    }

    private List<Object> nestedItems(Map<String, Object> payload, String fieldName) {
        List<Object> items = new ArrayList<>();
        appendItems(items, payload.get(fieldName));
        for (Object step : automationSteps(payload)) appendItems(items, asMap(step).get(fieldName));
        return items;
    }

    private void appendItems(List<Object> destination, Object value) {
        if (value instanceof List<?> values) destination.addAll(values);
        else if (value != null) destination.add(value);
    }

    private List<Object> failureDetails(Map<String, Object> payload) {
        List<Object> failures = new ArrayList<>();
        appendItems(failures, payload.get("error"));
        for (Object item : automationSteps(payload)) {
            Map<String, Object> step = asMap(item);
            Object error = step.get("error");
            if ((error != null && !String.valueOf(error).isBlank()) || "FAILED".equals(step.get("status"))) {
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("sequence", step.get("sequence"));
                detail.put("stepName", step.get("stepName"));
                detail.put("status", step.get("status"));
                detail.put("error", error == null ? "" : error);
                failures.add(detail);
            }
        }
        return failures;
    }

    private String renderEnvironment(Map<String, String> variables) {
        StringBuilder output = new StringBuilder();
        variables.forEach((variable, source) -> output.append("# Value for ").append(source).append("\n")
                .append(variable).append("=\n"));
        return output.toString();
    }

    private Map<String, Object> asMap(Object value) {
        if (!(value instanceof Map<?, ?> map)) return Map.of();
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((key, item) -> result.put(String.valueOf(key), item));
        return result;
    }

    private String requireText(String value, String message) {
        if (value == null || value.isBlank()) throw new BusinessException(400, message);
        return value.trim();
    }

    private String yamlValue(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(value);
        } catch (Exception exception) {
            throw new BusinessException(500, "Unable to render generated Skill");
        }
    }

    public record GeneratedSkillPackage(String name, String description, String sourceType, Long sourceId,
                                        String protocol, Map<String, String> files,
                                        Map<String, String> environmentVariables, String operator) {
        public GeneratedSkillPackage {
            files = Collections.unmodifiableMap(new LinkedHashMap<>(files));
            environmentVariables = Collections.unmodifiableMap(new LinkedHashMap<>(environmentVariables));
            if (!files.keySet().containsAll(REQUIRED_PATHS) || files.size() != REQUIRED_PATHS.size()) {
                throw new IllegalArgumentException("Generated Skill files must use the required paths");
            }
        }
    }
}
