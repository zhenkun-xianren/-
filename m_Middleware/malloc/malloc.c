#include "malloc.h"
#include "stdio.h"
#include "string.h"

#define OS_FREERTOS

#ifdef OS_FREERTOS

#include "FreeRTOS.h"
#include "semphr.h"

static SemaphoreHandle_t tlsf_lock = NULL; /**< FreeRTOS 互斥锁，线程安全 */

#endif

uint8_t rambuf[RAM_SIZE_MAX] __attribute__((aligned(64)));

#define TLSF_DEBUG 1           /**< 调试等级，2 为详细打印 malloc/free/合并信息 */
#define CACHE_ALIGN 64         /**< 缓存行对齐大小 */
#define ALIGN_SIZE CACHE_ALIGN /**< 内存对齐字节数 */
#define BLOCK_MAGIC 0xA55AA55A /**< 魔数，用于检测块有效性 */


/**
 * @brief 内存块头结构体
 * 
 * 每个内存块在 ram 中由此结构体管理，存储块大小、状态和链表指针
 */
typedef struct block_header {
    uint32_t magic;           /**< 魔数，用于检查内存块是否有效 */
    size_t size;              /**< 内存块可用大小（不包含 header） */
    uint8_t free;             /**< 标志位，1=空闲，0=已分配 */
    struct block_header* next;/**< 指向下一个空闲块 */
    struct block_header* prev;/**< 指向前一个空闲块 */
} block_header_t;

static uint8_t* g_pool;               /**< 内存池起始地址 */
static size_t g_pool_size;            /**< 内存池大小 */
static size_t used_mem = 0;           /**< 已使用内存总量 */
static block_header_t* free_list = NULL; /**< 空闲块链表 */


/**
 * @brief 内存对齐函数
 */
static size_t align_up(size_t x) { return (x + (ALIGN_SIZE - 1)) & ~(ALIGN_SIZE - 1); }

/**
 * @brief 获取锁
 */
static void lock() {
#ifdef OS_FREERTOS
        //if(tlsf_lock) xSemaphoreTake(tlsf_lock, portMAX_DELAY);
#endif
    }

/**
 * @brief 释放锁
 */
static void unlock() { 
#ifdef OS_FREERTOS
       // if(tlsf_lock) xSemaphoreGive(tlsf_lock); 
#endif
    }

/**
 * @brief 插入空闲块到链表
 */
static void insert_free(block_header_t* b) {
    b->free = 1;
    b->next = free_list;
    b->prev = NULL;
    if(free_list) free_list->prev = b;
    free_list = b;
}

/**
 * @brief 从空闲链表移除块
 */
static void remove_free(block_header_t* b) {
    if(b->prev) b->prev->next = b->next;
    else free_list = b->next;
    if(b->next) b->next->prev = b->prev;
    b->free = 0;
}

/**
 * @brief 向后合并相邻空闲块
 */
static block_header_t* merge_next(block_header_t* b) {
    block_header_t* next = (block_header_t*)((uint8_t*)b + sizeof(block_header_t) + b->size);
    if((uint8_t*)next < g_pool + g_pool_size && next->free && next->magic==BLOCK_MAGIC) {
        remove_free(next);
        b->size += sizeof(block_header_t) + next->size;
        if(TLSF_DEBUG>=2) printf("[TLSF] merge_next %p + %p -> %u\r\n", b, next, b->size);
    }
    return b;
}

/**
 * @brief 向前合并相邻空闲块
 */
static block_header_t* merge_prev(block_header_t* b) {
    block_header_t* cur = free_list;
    while(cur) {
        block_header_t* next = (block_header_t*)((uint8_t*)cur + sizeof(block_header_t) + cur->size);
        if(next == b) {
            remove_free(cur);
            cur->size += sizeof(block_header_t) + b->size;
            if(TLSF_DEBUG>=2) printf("[TLSF] merge_prev %p <- %p -> %u\r\n", cur, b, cur->size);
            return cur;
        }
        cur = cur->next;
    }
    return b;
}

/**
 * @brief 在空闲链表中查找合适大小块
 */
static block_header_t* find_fit(size_t size) {
    block_header_t* cur = free_list;
    while(cur) {
        if(cur->size >= size) return cur;
        cur = cur->next;
    }
    return NULL;
}

/**
 * @brief 分割块
 */
static void split_block(block_header_t* b, size_t size) {
    if(b->size >= size + sizeof(block_header_t) + ALIGN_SIZE) {
        block_header_t* newb = (block_header_t*)((uint8_t*)b + sizeof(block_header_t) + size);
        newb->magic = BLOCK_MAGIC;
        newb->size = b->size - size - sizeof(block_header_t);
        newb->free = 1;
        b->size = size;
        insert_free(newb);
        if(TLSF_DEBUG>=2) printf("[TLSF] split block: old=%p new=%p newsize=%u\r\n", b, newb, newb->size);
    }
}

/**
 * @brief 初始化内存池
 */
void ram_tlsf_init(void* mem, size_t bytes) {
    g_pool = (uint8_t*)mem;
    g_pool_size = bytes;
    //tlsf_lock = xSemaphoreCreateMutex();

    free_list = (block_header_t*)g_pool;//设置空闲列表的首地址
    free_list->magic = BLOCK_MAGIC;
    free_list->size = bytes - sizeof(block_header_t);
    free_list->free = 1;
    free_list->next = free_list->prev = NULL;
    used_mem = 0;

    //printf("[TLSF] init pool=%p size=%u\r\n", g_pool, bytes);
}

/**
 * @brief 分配内存
 */
void* ram_malloc(size_t size) {
    size = align_up(size);
    lock();

    block_header_t* b = find_fit(size);//寻找合适的内存块
    if(!b) {
        unlock();
        //printf("[TLSF] malloc failed size=%u\r\n", size);
        return NULL;
    }

    remove_free(b);
    split_block(b, size);

    b->magic = BLOCK_MAGIC;
    used_mem += b->size + sizeof(block_header_t);

    if(TLSF_DEBUG>=2)
        printf("[TLSF] alloc %u @ %p\r\n", size, (uint8_t*)b + sizeof(block_header_t));

    unlock();
    return (uint8_t*)b + sizeof(block_header_t);
}

/**
 * @brief 释放内存
 */
void ram_free(void* ptr) {
    if(!ptr) return;
    lock();

    block_header_t* b = (block_header_t*)((uint8_t*)ptr - sizeof(block_header_t));

    if(b->magic != BLOCK_MAGIC) {
        printf("[TLSF] ERROR invalid free %p\r\n", ptr);
        unlock();
        return;
    }

    used_mem -= b->size + sizeof(block_header_t);
    insert_free(b);

    b = merge_next(b);
    b = merge_prev(b);

    if(TLSF_DEBUG>=2)
        printf("[TLSF] free %p size=%u\r\n", ptr, b->size);

    unlock();
}

/**
 * @brief 获取总空闲内存
 */
uint32_t ram_get_free_size(void) {
    return g_pool_size - used_mem;
}

/**
 * @brief 获取已使用内存
 */
uint32_t ram_get_used_size(void) {
    return used_mem;
}

/**
 * @brief 打印空闲块信息
 */
void ram_dump(void) {
    lock();
    block_header_t* cur = free_list;
    printf("[TLSF] free list:\r\n");
    while(cur) {
        printf("  %p size=%u free=%u\r\n", cur, cur->size, cur->free);
        cur = cur->next;
    }
    unlock();
}

/**
 * @brief 获取当前空闲块数量
 */
uint32_t ram_get_free_block_count(void) {
    lock();
    uint32_t count = 0;
    block_header_t* cur = free_list;
    while(cur) {
        count++;
        cur = cur->next;
    }
    unlock();
    return count;
}

/**
 * @brief 重新分配内存块
 * @param ptr 原内存指针
 * @param size 新大小
 * @return 新分配内存指针，失败返回 NULL
 */
void* ram_realloc(void* ptr, size_t size) {
    if (!ptr) return ram_malloc(size); // NULL -> malloc
    if (size == 0) {                     // size=0 -> free
        ram_free(ptr);
        return NULL;
    }

    lock();

    block_header_t* b = (block_header_t*)((uint8_t*)ptr - sizeof(block_header_t));
    if(b->magic != BLOCK_MAGIC) {
        printf("[TLSF] ERROR invalid realloc %p\r\n", ptr);
        unlock();
        return NULL;
    }

    size = align_up(size);

    // 如果新大小小于或等于原大小，可以直接使用，并尝试分裂
    if(size <= b->size) {
        split_block(b, size);
        unlock();
        return ptr;
    }

    // 尝试合并下一个空闲块
    block_header_t* next = (block_header_t*)((uint8_t*)b + sizeof(block_header_t) + b->size);
    if((uint8_t*)next < g_pool + g_pool_size && next->free && next->magic==BLOCK_MAGIC) {
        remove_free(next);
        b->size += sizeof(block_header_t) + next->size;
        split_block(b, size);
        unlock();
        return ptr;
    }

    // 无法扩展，则申请新内存，复制原数据
    unlock();
    void* new_ptr = ram_malloc(size);
    if(!new_ptr) return NULL;

    memcpy(new_ptr, ptr, b->size); // 拷贝旧数据
    ram_free(ptr);

    return new_ptr;
}

/*压力测试*/


// #define POOL_ADDR   ((void*)0xC0400000)  // ram 起始地址
// #define POOL_SIZE   (28*1024*1024)       // 28 MB
// #define NUM_SMALL_OBJS  20
// #define SMALL_SIZE      64
// #define LARGE_SIZE      (32*1024)        // 32 KB

// typedef struct {
//     uint8_t buf[SMALL_SIZE];
// } small_obj_t;

// // 假设你的 ram TLSF 接口函数
// extern void ram_tlsf_init(void* mem_pool, size_t pool_size);
// extern void* ram_malloc(size_t size);
// extern void  ram_free(void* ptr);


// void tlsf_max_stress_test(void* mem_pool, size_t pool_size)
// {
//     printf("=== TLSF Max Stress Test Start ===\n");

//     ram_tlsf_init(mem_pool, pool_size);

//     small_obj_t* small_objs[NUM_SMALL_OBJS] = {0};
//     void* large_block = NULL;

//     // 1. 分配所有小块
//     for(int i=0; i<NUM_SMALL_OBJS; i++) {
//         small_objs[i] = (small_obj_t*)ram_malloc(sizeof(small_obj_t));
//         if(small_objs[i]) {
//             memset(small_objs[i]->buf, i, SMALL_SIZE);
//         } else {
//             printf("[ERROR] alloc small_objs[%d] failed\n", i);
//         }
//     }

//     // 2. 分配大块
//     large_block = ram_malloc(LARGE_SIZE);
//     if(large_block) {
//         memset(large_block, 0xAA, LARGE_SIZE);
//     } else {
//         printf("[ERROR] alloc large_block failed\n");
//     }

//     // 3. 校验小块数据完整性
//     for(int i=0; i<NUM_SMALL_OBJS; i++) {
//         if(small_objs[i]) {
//             for(int j=0; j<SMALL_SIZE; j++) {
//                 if(small_objs[i]->buf[j] != i) {
//                     printf("[ERROR] small_objs[%d]->buf[%d] corrupted val=%02x\n",
//                              i, j, small_objs[i]->buf[j]);
//                 }
//             }
//         }
//     }

//     // 4. 校验大块数据完整性
//     if(large_block) {
//         uint8_t* p = (uint8_t*)large_block;
//         for(size_t k=0; k<LARGE_SIZE; k+=1024) { // 每 KB 抽查
//             if(p[k] != 0xAA) {
//                 printf("[ERROR] large_block corrupted offset %u val=%02x\n",
//                          (unsigned)k, p[k]);
//             }
//         }
//     }

//     // 5. 释放所有小块和大块
//     for(int i=0; i<NUM_SMALL_OBJS; i++) {
//         if(small_objs[i]) ram_free(small_objs[i]);
//     }
//     if(large_block) ram_free(large_block);

//     printf("=== TLSF Max Stress Test End ===\n");
// }

