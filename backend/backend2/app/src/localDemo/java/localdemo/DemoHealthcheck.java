package localdemo;
public final class DemoHealthcheck {
 public static void main(String[] args)throws Exception{var r=java.net.http.HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(2)).build().send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:8080/actuator/health/readiness")).timeout(java.time.Duration.ofSeconds(3)).GET().build(),java.net.http.HttpResponse.BodyHandlers.ofString());if(r.statusCode()!=200||!r.body().contains("UP"))System.exit(1);}
}
