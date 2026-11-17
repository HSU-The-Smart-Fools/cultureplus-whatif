package com.whatif.aiclient.http;

import tools.jackson.databind.JsonNode;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Reject, never rewrite or regenerate a paid answer. Not a complete privacy/semantic classifier. */
final class InterviewOutputQuality {
    static final String VERSION="openai-minimal-quality.1";
    private static final Pattern UNSUPPORTED=Pattern.compile("(?iu)공개되지|미공개|실제.{0,8}(설문|관객|이용자)|LG.{0,10}(분석|자료|기반)|정확도|검증된.{0,8}(효과|확률)|[0-9]+\\s*명.{0,8}(방문|예상)|https?://|www\\.|[<>`]|[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}|(?:sk-|gh[pousr]_)[A-Z0-9_-]{12,}|(?:010|011)[ -]?[0-9]{3,4}[ -]?[0-9]{4}|[A-Z]:[\\\\/]");
    static boolean acceptable(JsonNode answers){
        if(!answers.isArray()||answers.size()<4||answers.size()>24)return false;
        Set<String> comments=new HashSet<>();
        for(var answer:answers){
            for(String key:List.of("barrier","channel","comment","would_change_mind")){
                var value=answer.path(key);if(!value.isString())return false;
                String text=Normalizer.normalize(value.asString(),Normalizer.Form.NFKC);
                if(text.isBlank()||text.codePointCount(0,text.length())>80||UNSUPPORTED.matcher(text).find()||text.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT))return false;
            }
            comments.add(answer.path("comment").asString().strip());
        }
        return comments.size()>=(answers.size()+1)/2;
    }
}
