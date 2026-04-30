// tlsf_ram.h
#ifndef __MALLOC_H__
#define __MALLOC_H__

#include <stdint.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

#define RAM_SIZE_MAX  (1024*12) /**< 最大支持 64 MB 内存池 */

/**
 * @brief 初始化 ram TLSF 内存管理器
 * @param mem 指向内存池的起始地址
 * @param bytes 内存池大小（字节）
 */
void ram_tlsf_init(void* mem, size_t bytes);

/**
 * @brief 在 ram 中分配内存
 * @param size 需要分配的字节数
 * @return 指向分配内存的指针，如果失败返回 NULL
 */
void *ram_malloc(size_t size);

/**
 * @brief 释放之前分配的内存
 * @param ptr 指向要释放的内存指针
 */
void ram_free(void *ptr);

/**
 * @brief 获取当前可用的总空闲内存大小
 * @return 可用内存字节数
 */
uint32_t ram_get_free_size(void);

/**
 * @brief 获取当前已使用的内存大小
 * @return 已使用内存字节数
 */
uint32_t ram_get_used_size(void);

/**
 * @brief 输出当前空闲块链表信息，用于调试
 */
void ram_dump(void);

/**
 * @brief 获取当前空闲块数量
 * @return 空闲块数量
 */
uint32_t ram_get_free_block_count(void);

void* ram_realloc(void* ptr, size_t size);

//void tlsf_max_stress_test(void* mem_pool, size_t pool_size);

#ifdef __cplusplus
}
#endif

#endif

