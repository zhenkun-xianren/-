#ifndef __KEY_H
#define __KEY_H

#include "main.h"

#define KEY_CLOCK_ENABLE() do{                                      \
                                RCC->APB2ENR |= RCC_APB2ENR_IOPBEN; \
                                 RCC->APB2ENR |= RCC_APB2ENR_IOPAEN; \
                            }while (0)
                            
#define KEY1_PORT   GPIOB
#define KEY1_PIN    GPIO_PIN_12
#define KEY2_PORT   GPIOB
#define KEY2_PIN    GPIO_PIN_13
#define KEY3_PORT   GPIOB
#define KEY3_PIN    GPIO_PIN_14
							
/* ================== 配置区 ================== */

#define KEY_NUM               3

#define KEY_SCAN_PERIOD_MS    10
#define KEY_DEBOUNCE_MS       20
#define KEY_LONG_PRESS_MS    800

/* ================== 按键事件 ================== */

typedef enum
{
    KEY_NONE = 0,
    KEY_CLICK,
    KEY_PRESS,
    KEY_DOUBLE_CLICK,
} KeyEvent_t;

void Key_Init(void);
void Key_Task(void *pvParameters);

#endif
