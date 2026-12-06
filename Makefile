.PHONY: build test run server docker-build docker-run docker-server clean

build:
	mvn clean package -DskipTests -B

test:
	mvn test -B

run:
	mvn clean package -B && java -jar target/bond-pricing-engine.jar --input data/sample-evaluation.json --benchmark-count 5000 --threads 4

server:
	mvn clean package -B && java -jar target/bond-pricing-engine.jar --server

docker-build:
	docker build -t yubi-bond-pricer .

docker-run: docker-build
	docker run --rm yubi-bond-pricer

docker-server: docker-build
	docker run --rm -p 8080:8080 yubi-bond-pricer --server

clean:
	mvn clean -B
