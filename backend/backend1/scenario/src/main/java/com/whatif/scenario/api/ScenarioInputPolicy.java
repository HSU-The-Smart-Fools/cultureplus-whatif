package com.whatif.scenario.api;

/** Input validation capability, not a declaration of model support or REAL approval. */
public record ScenarioInputPolicy(String mode, boolean descriptionRequired, int descriptionMaxLength,
                                  boolean operatingTimeRequired) {
    public static ScenarioInputPolicy standard() {
        return new ScenarioInputPolicy("STANDARD", true, 5000, true);
    }
    public static ScenarioInputPolicy dailyPythonDemo() {
        return new ScenarioInputPolicy("DAILY_PYTHON_DEMO", false, 1000, false);
    }
    public static ScenarioInputPolicy standardPythonSync() {
        return new ScenarioInputPolicy("STANDARD_PYTHON_SYNC", true, 1000, true);
    }
}
