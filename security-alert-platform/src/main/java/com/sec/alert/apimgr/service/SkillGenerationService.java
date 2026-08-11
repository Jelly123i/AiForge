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
            flow.put("steps", automationSteps(payload));
        } else {
            flow.put("request", payload.get("request"));
        }
        String flowJson = writeJson(flow);
        return "import json\nimport os\nimport re\nimport urllib.error\nimport urllib.request\n\n"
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
                + "    try:\n        with urllib.request.urlopen(call) as response:\n            return response.status, response.read().decode()\n"
                + "    except urllib.error.HTTPError as error:\n        return error.code, error.read().decode()\n\n"
                + "def main():\n"
                + "    requests = FLOW.get('steps') or [FLOW.get('request')]\n"
                + "    for index, step in enumerate(requests, start=1):\n"
                + "        request = step.get('request') if isinstance(step, dict) and 'request' in step else step\n"
                + "        status, body = execute_request(request)\n        print(f'step {index}: {status}')\n        print(body)\n\n"
                + "if __name__ == '__main__':\n    main()\n";
    }

    private List<Object> automationSteps(Map<String, Object> payload) {
        Object values = payload.get("stepResults");
        if (!(values instanceof List<?> steps)) return List.of();
        return new ArrayList<>(steps);
    }

    private String renderApiFlow(String sourceType, Long sourceId, Map<String, Object> payload,
                                 Map<String, String> variables) {
        return "# API flow\n\n"
                + "- Source: " + sourceType + " #" + sourceId + "\n"
                + "- Protocol: REST\n\n"
                + "## Sanitized request and response samples\n```json\n" + writeJson(payload) + "\n```\n\n"
                + "## Variables\n```json\n" + writeJson(variables) + "\n```\n\n"
                + "## Operations\n```json\n" + writeJson(payload.getOrDefault("operationResults", List.of())) + "\n```\n\n"
                + "## Assertions\n```json\n" + writeJson(payload.getOrDefault("assertions", List.of())) + "\n```\n\n"
                + "## Failure details\n```json\n" + writeJson(payload.getOrDefault("error", "")) + "\n```\n";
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
