FROM eclipse-temurin:21-jre
RUN useradd --system bankshield
USER bankshield
COPY target/bankshield-gateway.jar /app.jar
EXPOSE 8085
ENTRYPOINT ["java", "-jar", "/app.jar"]
