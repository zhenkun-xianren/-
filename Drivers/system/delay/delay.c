#include "delay.h"

#ifdef OS_FREERTOS

#include "FreeRTOS.h"
#include "task.h"

#endif
/********************************** 

SysTick 结构体
    SysTick->CTRL寄存器(Control Register)
        Enable      0       0   R/W SysTick的定时器的使能位
        TICKINT     1       0   R/W 1 = SysTick倒数到0时产生SysTick异常请求中断
        CLKSOURCE   2       0   R/W 0 = HCLK 1 = HCLK/8
        COUNTFLAG   16      0   R   如果发生计时溢出则该标志位置1，读取该位或者写入CURRENT则值0 
    SysTick->Load寄存器    
        RELOAD      0~23    0   R/W 当倒数到0时将被重装载的值
    SysTick->Val寄存器
        CURRENT     0~23    0   读取时返回当前倒计数的值 写任意值则清除当前值和和COUNTFLAG

每一给HCLK信号计数值-1

************************************/



uint32_t g_fac_us;

/**
 * @brief 延时初始化函数
 * 
 * @param 1 系统时钟
 * @return NULL
 */
void delay_init(uint16_t sysclk)
{
    SysTick->CTRL |= (1 << 2);              /* SYSTICK使用内部时钟源,频率为HCLK*/
    g_fac_us = sysclk;                      /* 不论是否使用OS,g_fac_us都需要使用 */
    SysTick->CTRL |= 1 << 0;                /* 使能Systick */
    SysTick->LOAD = 0X0FFFFFFF;             /* 注意systick计数器24位，所以这里设置最大重装载值 */
}

/**
 * @brief     延时nus 
 * @note      无论是否使用OS, 都是用时钟摘取法来做us延时
 * @param     nus: 要延时的us数
 * @note      nus取值范围: 0 ~ (2^32 / fac_us) (fac_us一般等于系统主频, 自行套入计算)
 * @retval    无
 */
void delay_us(uint32_t nus)
{
    uint32_t ticks;
    uint32_t told, tnow, tcnt = 0;
    uint32_t reload = SysTick->LOAD;        /* LOAD的值 */
    ticks = nus * g_fac_us;                 /* 需要的节拍数 g_fac_us的HCLK周期为1us*/
    

    told = SysTick->VAL;                    /* 刚进入时的计数器值 */
    while (1)
    {
        tnow = SysTick->VAL;
        if (tnow != told)
        {
            if (tnow < told)
            {
                tcnt += told - tnow;        /* 这里注意一下SYSTICK是一个递减的计数器就可以了 */
            }
            else
            {
                tcnt += reload - tnow + told; /*发生溢出时的计算方式*/
            }
            told = tnow;
            if (tcnt >= ticks) 
            {
                break;                      /* 时间超过/等于要延迟的时间,则退出 */
            }
        }
    }
}

/**
 * @brief     延时nms
 * @param     nms: 要延时的ms数 (0< nms <= (2^32 / fac_us / 1000))(fac_us一般等于系统主频, 自行套入计算)
 * @retval    无
 */
void delay_ms(uint16_t nms)
{
    delay_us((uint32_t)(nms * 1000));                   /* 普通方式延时 */
}


