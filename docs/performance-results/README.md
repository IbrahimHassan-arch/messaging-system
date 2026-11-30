# Performance results

Run from the project root (all services and RabbitMQ running):

```
java tools/Bench.java --messages 300 --concurrency 8
```

Each run writes `bench-<time>.csv` (every sample: phase, index, latency in ms) and `bench-<time>-summary.txt` here.
Open the CSV in a spreadsheet to make the charts for the report. Results belong to the machine they were measured on, so keep the files you actually produced.
