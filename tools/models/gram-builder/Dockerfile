# SPDX-FileCopyrightText: 2026 Wanwen IME
# SPDX-License-Identifier: GPL-3.0-or-later
#
# 万文输入法 · 词级 RIME 语法模型 (.gram) 一键构建镜像
# 双阶段统一基于 ubuntu:24.04，确保 build_grammar 与动态库 ABI 完全一致

FROM ubuntu:24.04 AS builder

ENV DEBIAN_FRONTEND=noninteractive

RUN apt-get update && apt-get install -y --no-install-recommends \
    build-essential \
    ca-certificates \
    cmake \
    git \
    libboost-filesystem-dev \
    libboost-locale-dev \
    libboost-regex-dev \
    libboost-system-dev \
    libgoogle-glog-dev \
    libgtest-dev \
    libleveldb-dev \
    libmarisa-dev \
    libopencc-dev \
    libyaml-cpp-dev \
    ninja-build \
    pkg-config \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /src
RUN git clone --depth 1 https://github.com/rime/librime.git /src/librime && \
    git clone --depth 1 https://github.com/lotem/librime-octagram.git /src/librime/plugins/octagram

WORKDIR /src/librime
RUN cmake -B build -G Ninja \
    -DCMAKE_BUILD_TYPE=Release \
    -DBUILD_TEST=OFF \
    -DBUILD_SHARED_LIBS=ON \
    -DENABLE_EXTERNAL_PLUGINS=OFF && \
    cmake --build build --target build_grammar -j"$(nproc)" && \
    mkdir -p /opt/octagram/bin /opt/octagram/lib && \
    find build -name "build_grammar" -type f -executable -exec cp -v {} /opt/octagram/bin/build_grammar \; && \
    find build/lib -name "librime*.so*" -exec cp -av {} /opt/octagram/lib/ \;

# ------------------------------------------------------------------------------
# 运行时阶段（与 builder 同源 ubuntu:24.04）
# ------------------------------------------------------------------------------
FROM ubuntu:24.04

ENV DEBIAN_FRONTEND=noninteractive \
    PYTHONUNBUFFERED=1 \
    LD_LIBRARY_PATH=/usr/local/lib \
    HF_ENDPOINT=https://hf-mirror.com

RUN apt-get update && apt-get install -y --no-install-recommends \
    ca-certificates \
    libboost-filesystem1.83.0 \
    libboost-locale1.83.0 \
    libboost-regex1.83.0 \
    libboost-system1.83.0 \
    libgoogle-glog0v6t64 \
    libleveldb1d \
    libmarisa0 \
    libopencc1.1 \
    libyaml-cpp0.8 \
    python3 \
    python3-pip \
    python3-venv \
    && rm -rf /var/lib/apt/lists/*

COPY --from=builder /opt/octagram/bin/build_grammar /usr/local/bin/build_grammar
COPY --from=builder /opt/octagram/lib/ /usr/local/lib/
RUN chmod +x /usr/local/bin/build_grammar && ldconfig

RUN python3 -m venv /opt/venv
ENV PATH="/opt/venv/bin:$PATH"

WORKDIR /app
COPY requirements.txt /app/requirements.txt
RUN pip install --no-cache-dir -r /app/requirements.txt

COPY corpus_sources.json /app/corpus_sources.json
COPY scripts/ /app/scripts/
RUN chmod +x /app/scripts/*.py

ENTRYPOINT ["python3", "/app/scripts/run_pipeline.py"]
