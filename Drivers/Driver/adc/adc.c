#include "adc.h"

/**
 ****************************************************************************************************
 * @file        adc.c
 * @author      正点原子团队(ALIENTEK)
 * @version     V1.0
 * @date        2020-04-23
 * @brief       ADC 驱动代码
 * @license     Copyright (c) 2020-2032, 广州市星翼电子科技有限公司
 ****************************************************************************************************
 * @attention
 *
 * 实验平台:正点原子 STM32F103开发板
 * 在线视频:www.yuanzige.com
 * 技术论坛:www.openedv.com
 * 公司网址:www.alientek.com
 * 购买地址:openedv.taobao.com
 *
 * 修改说明
 * V1.0 20200423
 * 第一次发布
 *
 ****************************************************************************************************
 */

#include "adc.h"
#include "delay.h"
#include "system.h"
#include "stdio.h"

#define ADC1_CHANNEL_NUM 2

float adc1_channel_value[ADC1_CHANNEL_NUM] = {0};

/**
 * @brief       设置ADC通道采样时间
 * @param       adcx : adc结构体指针, ADC1 / ADC2
 * @param       ch   : 通道号, 0~17
 * @param       stime: 采样时间  0~7, 对应关系为:
 *   @arg       000, 1.5个ADC时钟周期        001, 7.5个ADC时钟周期
 *   @arg       010, 13.5个ADC时钟周期       011, 28.5个ADC时钟周期
 *   @arg       100, 41.5个ADC时钟周期       101, 55.5个ADC时钟周期
 *   @arg       110, 71.5个ADC时钟周期       111, 239.5个ADC时钟周期
 * @retval      无
 */
static void adc_channel_set(ADC_TypeDef *adcx, uint8_t ch, uint8_t stime)
{
    if (ch < 10)    /* 通道0~9,使用SMPR2配置 */
    {
        adcx->SMPR2 &= ~(7 << (3 * ch));        /* 通道ch 采样时间清空 */
        adcx->SMPR2 |= stime << (3 * ch);           /* 通道ch 采样周期设置,周期越高精度越高 */
    }
    else    /* 通道10~17,使用SMPR1配置 */
    {
        adcx->SMPR1 &= ~(7 << (3 * (ch - 10))); /* 通道ch 采样时间清空 */
        adcx->SMPR1 |= stime << (3 * (ch - 10));    /* 通道ch 采样周期设置,周期越高精度越高 */
    }
}
/**
 * @brief 配置ADC通道的GPIO口
 * 
 * @param 1 无
 * @return 无
 */
static void adc_gpio_config(void)
{
    ADC_ADC1_CHY_GPIO_CLK_ENABLE(); /* IO口时钟使能 */
    
    sys_gpio_set(ADC_ADC1_CHY0_GPIO_PORT, ADC_ADC1_CHY0_GPIO_PIN,
                 SYS_GPIO_MODE_AIN, 0, 0, SYS_GPIO_PUPD_PU);   /* AD采集引脚模式设置,模拟输入 */
//    sys_gpio_set(ADC_ADC1_CHY6_GPIO_PORT, ADC_ADC1_CHY6_GPIO_PIN,
//                 SYS_GPIO_MODE_AIN, 0, 0, SYS_GPIO_PUPD_PU);   /* AD采集引脚模式设置,模拟输入 */
}

/**
 * @brief       ADC初始化函数
 *   @note      本函数支持ADC1/ADC2任意通道, 但是不支持ADC3
 *              我们使用12位精度, ADC采样时钟=12M, 转换时间为: 采样周期 + 12.5个ADC周期
 *              设置最大采样周期: 239.5, 则转换时间 = 252 个ADC周期 = 21us
 * @param       无
 * @retval      无
 */
void adc_init(void)
{

    ADC_ADC1_CHY_CLK_ENABLE();      /* ADC时钟使能 */

    adc_gpio_config();             /* 配置ADC通道的GPIO口 */

    RCC->APB2RSTR |= RCC_APB2RSTR_ADC1RST;      /* ADC1 & ADC2 复位 */
    RCC->APB2RSTR &= ~RCC_APB2RSTR_ADC1RST;     

    /* ADC时钟来自 APB2, 即PCLK2, 频率为72Mhz, ADC最大时钟一般不要超过14M
     * 在72M主频条件下, 我们使用6分频, 得到PCLK2 / 6 = 12Mhz 的ADC时钟
     */
    RCC->CFGR &= ~RCC_CFGR_ADCPRE_Msk;          /* ADCPRE[1:0] ADC时钟预分频清零 */
    RCC->CFGR |= RCC_CFGR_ADCPRE_DIV6;          /* 设置ADC时钟预分频系数为 6, 即 PCLK2 / 6 = 12Mhz */

    ADC_ADCX->CR1 &= ADC_CR1_DUALMOD_Msk;       /* 工作模式清零 设置为独立工作模式*/
    
    if(ADC1_CHANNEL_NUM == 1)
    {
        ADC_ADCX->CR2 &= ~ADC_CR2_CONT_Msk;
        ADC_ADCX->CR1 &= ~ADC_CR1_SCAN_Msk;

    }
    else
    {
        ADC_ADCX->CR2 |= ADC_CR2_CONT;           /* 连续转换模式 */
        ADC_ADCX->CR1 |= ADC_CR1_SCAN;           /* 扫描模式*/
    }

    ADC_ADCX->CR2 &= ~ADC_CR2_ALIGN_Msk;        /* 数据右对齐 */
    ADC_ADCX->CR2 |= ADC_CR2_EXTSEL_Msk;        /* 软件控制转换 */
    ADC_ADCX->CR2 |= ADC_CR2_EXTTRIG;           /* 使用用外部触发(SWSTART)!!! 必须使用一个事件来触发 */

    ADC_ADCX->CR2 |= ADC_CR2_ADON;        /* 开启AD转换器 */

    ADC_ADCX->CR2 |= ADC_CR2_RSTCAL;        /* 使能复位校准 */

    while (ADC_ADCX->CR2 & ADC_CR2_RSTCAL); /* 等待校准结束 */

    /* 该位由软件设置并由硬件清除  在校准寄存器被初始化后该位将被清除 */
    ADC_ADCX->CR2 |= ADC_CR2_CAL;        /* 开启AD校准 */

    while (ADC_ADCX->CR2 & ADC_CR2_CAL); /* 等待校准结束 */
}



/**
 * @brief 获取 多通道 ADC 的转换结果
 * 
 * @param   ch  ADC 通道
 * @param   result  ADC 转换结果
 * @return  void
 */ 
void adc_get_multiple_results(uint8_t ch1, uint8_t ch2)
{

    uint16_t val = 0;

    // 设置 ADC 的采样时间等（根据需要配置）
    adc_channel_set(ADC_ADCX, ch1, 7);  // 设置 ch1 的采样时间
    adc_channel_set(ADC_ADCX, ch2, 7);  // 设置 ch2 的采样时间
    
    // 配置多个通道，更新 SQR1 和 SQR3
    ADC_ADCX->SQR3 &= ~ADC_SQR3_SQ1_Msk;    // 清除 SQ1 位
    ADC_ADCX->SQR3 |= (ch1 << 0);            // 设置 SQ1 为 ch1
    
    ADC_ADCX->SQR3 &= ~ADC_SQR3_SQ2_Msk;    // 清除 SQ2 位
    ADC_ADCX->SQR3 |= (ch2 << 5);            // 设置 SQ2 为 ch2
    
    ADC_ADCX->SQR1 &= ~ADC_SQR1_L_Msk;      // 设置转换序列长度
    ADC_ADCX->SQR1 |= (1 << 20);            // 设置 L 为 1，表示转换 2 个通道

    ADC_ADCX->CR2 |= ADC_CR2_SWSTART;       // 启动 ADC 转换    
    // 等待第一个通道的转换结果
    while (!(ADC_ADCX->SR & ADC_SR_EOC));
    val = ADC_ADCX->DR;                // 读取第一个通道结果
    adc1_channel_value[0] = (float)val/4096*3.3;// 读取第一个通道结果
    
    // 等待第二个通道的转换结果
    while (!(ADC_ADCX->SR & ADC_SR_EOC));
    val = ADC_ADCX->DR;                // 读取第二个通道结果
    adc1_channel_value[1] = (float)val/4096*3.3;// 读取第二个通道结果
}


/**
 * @brief       获得单通道ADC转换后的结果
 * @param       ch: 通道号, 0~17
 * @retval      无
 */
uint32_t adc_get_result(uint8_t ch)
{
    adc_channel_set(ADC_ADCX, ch, 7);           /* 设置ADCX对应通道采样时间为239.5个时钟周期 */

    ADC_ADCX->SQR3 &= ~(0X1F << 5 * 0);         /* 规则序列1通道清零 */
    ADC_ADCX->SQR3 |= ch << (5 * 0);            /* 规则序列1 通道 = ch */
    ADC_ADCX->CR2 |= ADC_CR2_SWSTART;           /* 启动规则转换通道 */

    while (!(ADC_ADCX->SR & ADC_SR_EOC));       /* 等待转换结束 */

    return ADC_ADCX->DR;                /* 返回adc值 */
}

/**
 * @brief       获取通道ch的转换值，取times次,然后平均
 * @param       ch      : 通道号, 0~17
 * @param       times   : 获取次数
 * @retval      通道ch的times次转换结果平均值
 */
uint32_t adc_get_result_average(uint8_t ch, uint8_t times)
{
    uint32_t temp_val = 0;
    uint8_t t;

    for (t = 0; t < times; t++)   /* 获取times次数据 */
    {
        temp_val += adc_get_result(ch);
        delay_ms(5);
    }

    return temp_val / times;    /* 返回平均值 */
}


