package com.sr71.camerabench;

import java.util.List;

interface Inference extends AutoCloseable {
    List<Box> detect(int[] rgb) throws Exception;
}
