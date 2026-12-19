# syntax=docker/dockerfile:1
FROM node:20.19.0-bookworm-slim@sha256:5cfa999422613d3b34f766cbb814d964cbfcb76aaf3607e805da21cccb352bac

WORKDIR /opt/appforge
COPY package.json package-lock.json ./
RUN npm ci --ignore-scripts --no-audit --no-fund \
    && mv node_modules /node_modules \
    && npm cache clean --force
