package com.whatif.aiclient.http;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;
import static org.junit.jupiter.api.Assertions.*;
class InterviewOutputQualityTest {
    tools.jackson.databind.JsonNode answers(){return OpenAiInterviewGatewayTest.JSON.readTree(OpenAiInterviewGatewayTest.response(4).at("/choices/0/message/content").asString()).get("answers");}
    @Test void validDifferentSyntheticAnswersPass(){assertTrue(InterviewOutputQuality.acceptable(answers()));}
    @Test void unsupportedNonPublicationClaimFails(){var rows=answers();((ObjectNode)rows.get(0)).put("barrier","전시 주제가 아직 공개되지 않았다.");assertFalse(InterviewOutputQuality.acceptable(rows));}
    @Test void missingInformationAsAQuestionIsAllowed(){var rows=answers();((ObjectNode)rows.get(0)).put("barrier","전시 주제가 무엇인지 확인하고 싶다.");assertTrue(InterviewOutputQuality.acceptable(rows));}
    @Test void repetitionsAreNotInventedIntoDiversity(){var rows=answers();for(var r:rows)((ObjectNode)r).put("comment","모두 같은 문장입니다.");assertFalse(InterviewOutputQuality.acceptable(rows));}
    @Test void privatePatternsControlsAndOverlengthFail(){for(String text:new String[]{"ＨＴＴＰＳ://example.invalid","010-1234-5678","sk-syntheticsecret123456","<script>실행</script>","안내\u202E문","가".repeat(81)}){var rows=answers();((ObjectNode)rows.get(0)).put("comment",text);assertFalse(InterviewOutputQuality.acceptable(rows));}}
}
