/* =========================================================
   types.js — Public API(P01~P08) 데이터 타입 (JSDoc)
   openapi_v1.3.json (v1.3.1) components.schemas 에서 자동으로 옮겼습니다. 손으로 고치지 말고
   계약이 바뀌면 다시 생성하세요. 필드 이름·enum·null 허용 여부가 계약과 같습니다.
   [이름] 으로 된 필드는 계약상 선택(키가 없을 수 있음), |null 은 키는 있지만 값이 null 일 수 있음.
   ========================================================= */

/**
 * @typedef {Object} PlannerOptions
 * @property {string} options_version
 * @property {Array<Option>} event_types
 * @property {Array<Option>} fee_types
 * @property {Array<Option>} indoor_outdoor
 * @property {Array<Option>} age_groups
 * @property {Array<Option>} days_of_week
 * @property {Array<Option>} genders
 * @property {Array<Option>} fee_bases
 * @property {Array<Option>} facility_types
 */

/**
 * @typedef {Object} Option
 * @property {string} code
 * @property {string} label
 */

/**
 * @typedef {Object} FacilitiesResponse
 * @property {Array<Facility>} facilities
 * @property {("MOCK"|"REAL")} data_mode
 */

/**
 * @typedef {Object} Facility
 * @property {string} facility_id
 * @property {string} name
 * @property {("ART_MUSEUM"|"MUSEUM"|"SCIENCE_MUSEUM"|"EXHIBITION_HALL"|"OTHER")} facility_type
 * @property {(string|null)} region
 * @property {(string|null)} address
 * @property {(number|null)} lat
 * @property {(number|null)} lon
 * @property {(("INDOOR"|"OUTDOOR"|"MIXED")|null)} indoor_outdoor
 */

/**
 * @typedef {Object} FacilityDetail
 * @property {string} facility_id
 * @property {string} name
 * @property {("ART_MUSEUM"|"MUSEUM"|"SCIENCE_MUSEUM"|"EXHIBITION_HALL"|"OTHER")} facility_type
 * @property {(string|null)} region
 * @property {(string|null)} address
 * @property {(number|null)} lat
 * @property {(number|null)} lon
 * @property {(("INDOOR"|"OUTDOOR"|"MIXED")|null)} indoor_outdoor
 * @property {Array<string>} aliases
 * @property {Coverage} data_coverage
 * @property {boolean} supported
 * @property {("MOCK"|"REAL")} data_mode
 */

/**
 * @typedef {Object} Coverage
 * @property {(string|null)} start_date
 * @property {(string|null)} end_date
 * @property {("CULTUREPLUS_WEEK"|null)} aggregation_unit
 * @property {(string|null)} reason_code
 */

/**
 * @typedef {Object} StructureRequest
 * @property {string} program_name
 * @property {("EXHIBITION"|"EXPERIENCE"|"EDUCATION"|"PERFORMANCE")} event_type
 * @property {string} description
 */

/**
 * @typedef {Object} StructureResponse
 * @property {string} dictionary_version
 * @property {Array<Attribute>} attributes
 * @property {("MOCK"|"REAL")} data_mode
 * @property {string} plan_id
 * @property {number} plan_version
 */

/**
 * @typedef {Object} Attribute
 * @property {string} attr_id
 * @property {("GENRE"|"FORMAT"|"BRAND"|"PERSON"|"IP")} type
 * @property {string} value
 * @property {string} evidence_text
 * @property {("program_name"|"description")} source_field
 * @property {"SUGGESTED"} status
 */

/**
 * @typedef {Object} ScenarioInput
 * @property {string} program_name
 * @property {("EXHIBITION"|"EXPERIENCE"|"EDUCATION"|"PERFORMANCE")} event_type
 * @property {string} description
 * @property {string} facility_id
 * @property {string} start_date
 * @property {string} end_date
 * @property {Schedule} operating_schedule
 * @property {Fee} [fee]
 * @property {(("INDOOR"|"OUTDOOR"|"MIXED")|null)} [indoor_outdoor]
 * @property {TargetAudience} [target_audience]
 * @property {Array<string>} [confirmed_attributes]
 * @property {string} [plan_id]
 * @property {number} [plan_version]
 */

/**
 * @typedef {Object} Schedule
 * @property {Array<("MON"|"TUE"|"WED"|"THU"|"FRI"|"SAT"|"SUN")>} days_of_week
 * @property {string} start_time
 * @property {string} end_time
 * @property {Array<string>} [closed_dates]
 */

/**
 * @typedef {Object} Fee
 * @property {("FREE"|"PAID"|"PARTIAL"|"UNDECIDED")} fee_type
 * @property {(number|null)} [adult_fee_krw]
 * @property {(number|null)} [child_fee_krw]
 * @property {("PER_PERSON"|"PER_SESSION"|"PACKAGE"|"UNKNOWN")} [fee_basis]
 */

/**
 * @typedef {Object} TargetAudience
 * @property {Array<("UNDER_10"|"10S"|"20S"|"30S"|"40S"|"50S"|"60S"|"70_PLUS")>} age_groups
 * @property {(("F"|"M"|"ALL"|"UNSPECIFIED")|null)} [gender]
 */

/**
 * @typedef {Object} ValidationResponse
 * @property {boolean} valid
 * @property {boolean} facility_supported
 * @property {boolean} predictable
 * @property {(string|null)} data_snapshot_id
 * @property {(string|null)} model_version
 * @property {Array<InputApplication>} inputs
 * @property {Array<Issue>} warnings
 * @property {Array<Issue>} issues
 * @property {("MOCK"|"REAL")} data_mode
 */

/**
 * @typedef {Object} InputApplication
 * @property {string} field
 * @property {("APPLIED"|"STORED"|"NOT_APPLICABLE")} status
 * @property {(string|null)} reason_code
 */

/**
 * @typedef {Object} Issue
 * @property {string} code
 * @property {string} message
 * @property {(string|null)} field
 */

/**
 * @typedef {Object} SimulationAccepted
 * @property {string} simulation_id
 * @property {string} plan_id
 * @property {"QUEUED"} status
 * @property {("MOCK"|"REAL")} data_mode
 * @property {string} forecast_origin
 * @property {number} poll_after_ms
 * @property {string} status_url
 * @property {string} result_url
 * @property {string} created_at
 */

/**
 * @typedef {Object} SimulationStatus
 * @property {string} simulation_id
 * @property {("QUEUED"|"RUNNING"|"COMPLETED"|"FALLBACK"|"UNSUPPORTED"|"FAILED")} status
 * @property {number} progress
 * @property {number} poll_after_ms
 * @property {(("DISPATCH"|"PREDICT"|"SAVE_RESULT")|null)} current_step
 * @property {Array<Step>} steps
 * @property {({code: string, message: string, field: (string|null), details: Object<string, *>, request_id: string}|null)} error
 * @property {("MOCK"|"REAL")} data_mode
 * @property {string} updated_at
 */

/**
 * @typedef {Object} Step
 * @property {("DISPATCH"|"PREDICT"|"SAVE_RESULT")} code
 * @property {("PENDING"|"RUNNING"|"COMPLETED"|"FAILED"|"SKIPPED")} status
 */

/**
 * @typedef {Object} SimulationResult
 * @property {"1.3.0"} contract_version
 * @property {string} simulation_id
 * @property {("COMPLETED"|"FALLBACK")} status
 * @property {("MOCK"|"REAL")} data_mode
 * @property {string} forecast_origin
 * @property {PlanSnapshot} plan
 * @property {TargetDefinition} target_definition
 * @property {string} data_snapshot_id
 * @property {Array<SourceCutoff>} source_cutoffs
 * @property {string} model_version
 * @property {string} executed_model_version
 * @property {Array<ScenarioRun>} scenario_runs
 * @property {Baseline} baseline
 * @property {Array<WeeklyPrediction>} weekly_predictions
 * @property {PeriodSummary} period_summary
 * @property {Comparison} comparison
 * @property {({basis: "REFERENCE_STATS", provenance: ("MOCK"|"DATA"), reference_period: {start_date: string, end_date: string}, source_snapshot_id: string, age_share: Array<Share>, gender_share: Array<Share>, target_comparison: (number|null), reason_code: (string|null)}|null)} audience
 * @property {({basis: "REFERENCE_STATS", provenance: ("MOCK"|"DATA"), reference_period: {start_date: string, end_date: string}, source_snapshot_id: string, bucket_definition_id: string, bucket_share: Array<Share>, reason_code: (string|null)}|null)} dwell
 * @property {Array<Analog>} historical_analogs
 * @property {Array<AppliedFeature>} applied_features
 * @property {Array<OmittedFeature>} omitted_features_with_reasons
 * @property {Array<InputApplication>} input_application
 * @property {DataQuality} data_quality
 * @property {({wape: (number|null), interval_target_coverage: (number|null), interval_observed_coverage: (number|null), evaluated_on: (string|null), reason_code: (string|null)}|null)} validation_metrics
 * @property {Array<Issue>} limitations
 * @property {Array<UnavailableMetric>} unavailable_metrics
 * @property {(string|null)} fallback_reason_code
 */

/**
 * @typedef {Object} PlanSnapshot
 * @property {string} plan_id
 * @property {number} plan_version
 * @property {Facility} facility
 * @property {NormalizedScenario} scenario
 */

/**
 * @typedef {Object} NormalizedScenario
 * @property {string} program_name
 * @property {("EXHIBITION"|"EXPERIENCE"|"EDUCATION"|"PERFORMANCE")} event_type
 * @property {string} description
 * @property {string} facility_id
 * @property {string} start_date
 * @property {string} end_date
 * @property {NormalizedSchedule} operating_schedule
 * @property {Fee} [fee]
 * @property {(("INDOOR"|"OUTDOOR"|"MIXED")|null)} [indoor_outdoor]
 * @property {TargetAudience} [target_audience]
 * @property {Array<string>} confirmed_attributes
 */

/**
 * @typedef {Object} NormalizedSchedule
 * @property {Array<("MON"|"TUE"|"WED"|"THU"|"FRI"|"SAT"|"SUN")>} days_of_week
 * @property {string} start_time
 * @property {string} end_time
 * @property {Array<string>} closed_dates
 */

/**
 * @typedef {Object} TargetDefinition
 * @property {"FACILITY_INFLOW"} target
 * @property {"PERSONS"} unit
 * @property {"CULTUREPLUS_WEEK"} aggregation_unit
 * @property {(boolean|null)} is_unique_persons
 * @property {"SUM_OF_WEEKLY_METRICS"} period_aggregation
 * @property {("MEAN"|"MEDIAN"|"MOCK_FIXED"|"UNSPECIFIED")} point_estimate_type
 */

/**
 * @typedef {Object} SourceCutoff
 * @property {string} source
 * @property {(string|null)} observed_through
 * @property {(string|null)} available_at
 * @property {string} snapshot_id
 * @property {(string|null)} reason_code
 */

/**
 * @typedef {Object} ScenarioRun
 * @property {("WITH_PROGRAM"|"WITHOUT_PROGRAM")} scenario
 * @property {("EXECUTED"|"REUSED_WITH_PROGRAM"|"NOT_RUN")} run_status
 * @property {(string|null)} model_version
 * @property {(string|null)} data_snapshot_id
 * @property {(string|null)} forecast_origin
 * @property {(string|null)} feature_set_version
 * @property {Array<string>} target_week_start_dates
 * @property {Array<"NEW_PROGRAM">} excluded_feature_groups
 * @property {(string|null)} reason_code
 */

/** Before. After와 같은 실행 모델·data_snapshot_id·forecast_origin·대상 주차에서 NEW_PROGRAM 특징 그룹만 제외한 모델상 가상 조건의 점추정. 실제 미개최 관측값이나 검증된 인과적 반사실이 아니다.
 * @typedef {Object} Baseline
 * @property {"MODEL_WITHOUT_PROGRAM"} method
 * @property {false} is_counterfactual
 * @property {"MODEL_CONDITIONAL"} counterfactual_basis
 * @property {"EXCLUDE_NEW_PROGRAM"} selection_rule
 * @property {(number|null)} period_total
 * @property {("VALIDATED"|"NOT_VALIDATED"|"NOT_EVALUATED")} validation_status
 * @property {("MOCK"|"MODEL")} provenance
 * @property {(string|null)} reason_code
 */

/**
 * @typedef {Object} WeeklyPrediction
 * @property {Week} week
 * @property {(number|null)} baseline
 * @property {{estimate: number, lower: (number|null), upper: (number|null), interval_reason_code: (string|null)}} with_program
 * @property {Comparison} comparison
 * @property {("MOCK"|"MODEL"|"DATA")} provenance
 */

/**
 * @typedef {Object} Week
 * @property {number} year
 * @property {number} month
 * @property {number} week_of_month
 * @property {string} start_date
 * @property {string} end_date
 * @property {string} overlap_start_date
 * @property {string} overlap_end_date
 * @property {Array<string>} program_operating_days
 */

/** 동일 모델에서 프로그램 조건 유무에 따른 예측 차이. 순증 방문객·인과효과가 아니다.
 * @typedef {Object} Comparison
 * @property {(number|null)} absolute_change
 * @property {(number|null)} percent_change
 * @property {"MODEL_SCENARIO_DIFFERENCE"} comparison_type
 * @property {false} is_causal_effect
 * @property {(string|null)} reason_code
 */

/**
 * @typedef {Object} PeriodSummary
 * @property {(number|null)} baseline_total
 * @property {number} with_program_total
 * @property {(number|null)} lower
 * @property {(number|null)} upper
 * @property {(string|null)} interval_reason_code
 * @property {"FULL_SOURCE_WEEKS_NOT_EXACT_EVENT_DAYS"} aggregation_note_code
 * @property {string} requested_start_date
 * @property {string} requested_end_date
 * @property {string} aggregated_start_date
 * @property {string} aggregated_end_date
 * @property {number} week_count
 */

/**
 * @typedef {Object} Share
 * @property {string} code
 * @property {(number|null)} share
 * @property {(string|null)} reason_code
 */

/**
 * @typedef {Object} Analog
 * @property {string} event_id
 * @property {string} event_name
 * @property {string} facility_id
 * @property {{start_date: string, end_date: string}} period
 * @property {(number|null)} actual_weekly_visits_avg
 * @property {Array<string>} matched_conditions
 * @property {Array<string>} different_conditions
 * @property {("MOCK"|"DATA")} provenance
 */

/**
 * @typedef {Object} AppliedFeature
 * @property {string} name
 * @property {("PREDICTION"|"BASELINE"|"ANALOG"|"REFERENCE_STATS")} purpose
 * @property {("MOCK"|"DATA"|"MODEL")} provenance
 * @property {("FACILITY_PROFILE"|"CALENDAR"|"HORIZON"|"KNOWN_CONCURRENT_EVENTS"|"NEW_PROGRAM"|"MOCK_FIXTURE")} feature_group
 */

/**
 * @typedef {Object} OmittedFeature
 * @property {string} feature
 * @property {string} reason_code
 */

/**
 * @typedef {Object} DataQuality
 * @property {("HIGH"|"MEDIUM"|"LOW"|"UNKNOWN")} sufficiency
 * @property {number} analog_count
 * @property {(number|null)} training_row_count
 * @property {Array<string>} rare_conditions
 * @property {Array<string>} out_of_range_inputs
 * @property {Array<string>} reason_codes
 */

/**
 * @typedef {Object} UnavailableMetric
 * @property {("audience"|"dwell"|"weekly_interval"|"period_interval"|"baseline"|"validation_metrics")} metric
 * @property {string} reason_code
 */

/**
 * @typedef {Object} ApiError
 * @property {ErrorDetail} error
 */

/**
 * @typedef {Object} ErrorDetail
 * @property {string} code
 * @property {string} message
 * @property {(string|null)} field
 * @property {Object<string, *>} details
 * @property {string} request_id
 */

export {};
