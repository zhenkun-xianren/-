#include "cm_backtrace.h"
#include "freertos_task_info.h"
#include <stdio.h>

/* 打印任务和堆栈信息 */
static void print_task_info(void)
{
    uint32_t cur_sp = cmb_get_sp();
    uint32_t cur_msp = cmb_get_msp();
    uint32_t cur_psp = cmb_get_psp();

    cmb_println("=== CMBacktrace Task Info ===");
    cmb_println("Current SP: 0x%08lX", (unsigned long)cur_sp);
    cmb_println("MSP: 0x%08lX, PSP: 0x%08lX", (unsigned long)cur_msp, (unsigned long)cur_psp);

#if (CMB_OS_PLATFORM_TYPE == CMB_OS_PLATFORM_FREERTOS)
    cmb_println("Task name: %s", vTaskName());
    cmb_println("Task stack free: %u bytes", vTaskStackSize());
#endif
}

/* 测试触发 HardFault */
void trigger_hardfault(void)
{
    volatile int *p = (int *)0x12345678;  // 非法地址
    *p = 0;                               // 强制触发 HardFault
}

/* CMBacktrace 测试任务 */
static void vCMBacktraceTestTask(void *pvParameters)
{
    while (1)
    {
        /* 打印当前任务信息 */
        print_task_info();

        /* 每 10 秒触发一次异常测试（可注释掉） */
        trigger_hardfault();

        vTaskDelay(pdMS_TO_TICKS(10000));
    }
}

/* 创建测试任务接口 */
void create_cm_backtrace_test_task(void)
{
    xTaskCreate(vCMBacktraceTestTask, "CMBackTest", 1024, NULL, tskIDLE_PRIORITY + 1, NULL);
}